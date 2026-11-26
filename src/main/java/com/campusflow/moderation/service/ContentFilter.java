package com.campusflow.moderation.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.moderation.entity.BannedKeyword;
import com.campusflow.moderation.entity.KeywordAction;
import com.campusflow.moderation.entity.ReportReason;
import com.campusflow.moderation.repository.BannedKeywordRepository;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Checks user text against the banned keyword list.
 * <p>
 * Text and keywords are normalised first (lower case, punctuation and repeated spaces removed,
 * "l.u.a d.a.o" joined back to "lua dao"), and keywords only match whole words. Multi-word phrases
 * also match when typed without Vietnamese accents ("ma tuy"); single words must match with their
 * accents, because without them many short words collide with harmless ones.
 */
@Component
@RequiredArgsConstructor
public class ContentFilter {

    /** Keyword changes made on another server instance are picked up within this time. */
    private static final Duration RELOAD_AFTER = Duration.ofMinutes(5);
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    /** Single letters joined by separators to dodge filters: "l.u.a", "l-u-a" (but not "chuyen-khoan"). */
    private static final Pattern SPELLED_OUT =
            Pattern.compile("(?<![\\p{L}\\p{N}])\\p{L}(?:[.*_\\-|]+\\p{L})+(?![\\p{L}\\p{N}])");
    private static final Pattern SEPARATORS = Pattern.compile("[.*_\\-|]+");
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final BannedKeywordRepository keywordRepository;
    private volatile Snapshot snapshot = new Snapshot(List.of(), Instant.EPOCH);

    /** A keyword that matched. */
    public record Match(String phrase, KeywordAction action, ReportReason reason) {
    }

    /** What a text contained: nothing, or keywords that send it to the moderators. */
    public record Screening(List<Match> flagged) {

        public static final Screening CLEAN = new Screening(List.of());

        public boolean isFlagged() {
            return !flagged.isEmpty();
        }

        public String phrases() {
            return String.join(", ", flagged.stream().map(Match::phrase).toList());
        }
    }

    private record Compiled(BannedKeyword keyword, Pattern accented, Pattern unaccented) {
    }

    private record Snapshot(List<Compiled> keywords, Instant loadedAt) {
    }

    /**
     * Refuses the text when it contains a blocked keyword (400, naming the word so the student can
     * fix it); otherwise returns the flagged keywords, if any. Null texts are ignored.
     */
    public Screening screen(String... texts) {
        String joined = String.join(" ", java.util.Arrays.stream(texts).filter(Objects::nonNull).toList());
        if (joined.isBlank()) {
            return Screening.CLEAN;
        }
        String accented = " " + normalise(joined) + " ";
        String unaccented = " " + stripAccents(accented) + " ";
        List<Match> flagged = new ArrayList<>();
        for (Compiled compiled : keywords()) {
            boolean hit = compiled.accented().matcher(accented).find()
                    || (compiled.unaccented() != null && compiled.unaccented().matcher(unaccented).find());
            if (!hit) {
                continue;
            }
            BannedKeyword keyword = compiled.keyword();
            if (keyword.getAction() == KeywordAction.BLOCK) {
                throw ApiException.badRequest("Your text contains a prohibited term (\"" + keyword.getPhrase()
                        + "\"); please remove it");
            }
            flagged.add(new Match(keyword.getPhrase(), keyword.getAction(), keyword.getReason()));
        }
        return flagged.isEmpty() ? Screening.CLEAN : new Screening(List.copyOf(flagged));
    }

    /**
     * Every keyword in the text, blocked or flagged, without refusing anything. Used for private
     * chat, where messages are only annotated with a warning for the reader.
     */
    public List<Match> inspect(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String accented = " " + normalise(text) + " ";
        String unaccented = " " + stripAccents(accented) + " ";
        List<Match> found = new ArrayList<>();
        for (Compiled compiled : keywords()) {
            if (compiled.accented().matcher(accented).find()
                    || (compiled.unaccented() != null && compiled.unaccented().matcher(unaccented).find())) {
                BannedKeyword keyword = compiled.keyword();
                found.add(new Match(keyword.getPhrase(), keyword.getAction(), keyword.getReason()));
            }
        }
        return found;
    }

    /** Call after the keyword list changed on this instance. */
    public void reload() {
        snapshot = new Snapshot(compile(keywordRepository.findAll()), Instant.now());
    }

    private List<Compiled> keywords() {
        Snapshot current = snapshot;
        if (current.loadedAt().plus(RELOAD_AFTER).isBefore(Instant.now())) {
            reload();
            current = snapshot;
        }
        return current.keywords();
    }

    private static List<Compiled> compile(List<BannedKeyword> keywords) {
        List<Compiled> compiled = new ArrayList<>(keywords.size());
        for (BannedKeyword keyword : keywords) {
            String phrase = normalise(keyword.getPhrase());
            if (phrase.isEmpty()) {
                continue;
            }
            String plain = stripAccents(phrase);
            boolean multiWord = phrase.contains(" ");
            compiled.add(new Compiled(keyword, wholeWords(phrase),
                    multiWord && !plain.equals(phrase) ? wholeWords(plain) : null));
        }
        return compiled;
    }

    private static Pattern wholeWords(String phrase) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(phrase) + "(?![\\p{L}\\p{N}])");
    }

    /** Lower case, composed accents, evasion separators removed, everything else collapsed to single spaces. */
    static String normalise(String text) {
        String lower = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        String joined = SPELLED_OUT.matcher(lower)
                .replaceAll(match -> SEPARATORS.matcher(match.group()).replaceAll(""));
        return NOT_WORD.matcher(joined).replaceAll(" ").strip();
    }

    static String stripAccents(String text) {
        String decomposed = Normalizer.normalize(text.replace('đ', 'd'), Normalizer.Form.NFD);
        return MARKS.matcher(decomposed).replaceAll("");
    }
}
