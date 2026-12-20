package com.campusflow.insight;

import com.campusflow.wallet.WalletQueries;
import com.campusflow.wallet.WalletQueries.Withdrawal;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Overviews of whole queues for staff: every wallet withdrawal waiting for a transfer, every open complaint and
 * problem report. Patterns are found with SQL over all data and ranked with simple, explainable scores;
 * the AI only reads the top of that list and writes a worklist. Staff still open each case and decide.
 */
@Service
public class RiskDigestService {

    static final int TOP = 20;
    /** Vietnamese worklists over many cases need room; a cut-off note is worse than a slightly longer one. */
    static final int DIGEST_TOKENS = 3000;

    private final RiskSignals signals;
    private final WalletQueries wallets;
    private final InsightCache cache;

    public RiskDigestService(RiskSignals signals, WalletQueries wallets, InsightCache cache) {
        this.signals = signals;
        this.wallets = wallets;
        this.cache = cache;
    }

    /** Admins: what to check before transferring money, and patterns across all payments. */
    public AiInsightResponse paymentDigest() {
        Instant now = Instant.now();
        WalletQueries.AdminView view = wallets.admin(0, null);
        List<Withdrawal> open = view.withdrawals().stream()
                .filter(entry -> List.of("PENDING", "PROCESSING", "REVIEW_REQUIRED").contains(entry.status()))
                .toList();

        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("overview", signals.paymentOverview());
        facts.put("queue", Map.of(
                "withdrawalsWaiting", open.size(),
                "withdrawalsVnd", open.stream().mapToLong(Withdrawal::amount).sum(),
                "walletBalancesVnd", view.summary().walletsAvailable(),
                "escrowHeldVnd", view.summary().escrowHeld(),
                "blocked", open.stream().filter(entry -> entry.blockedReason() != null).count(),
                "withRiskFlags", open.stream().filter(entry -> !entry.riskFlags().isEmpty()).count()));
        facts.put("riskiestTransfers", open.stream()
                .sorted(Comparator.comparingInt(RiskDigestService::transferScore).reversed())
                .limit(TOP)
                .map(entry -> transferRow(entry, now))
                .toList());
        Map<String, Object> patterns = new LinkedHashMap<>();
        patterns.put("sharedBankAccounts", signals.sharedBankAccounts());
        patterns.put("repeatedBuyerSellerPairs", signals.repeatedPairs());
        patterns.put("sellersWithRefundsOrLostComplaints", signals.sellersWithRefunds());
        patterns.put("buyersWithManyComplaints", signals.buyersWithManyClaims());
        patterns.put("buyersWithManyReturns", signals.buyersWithManyReturns());
        facts.put("patterns", patterns);
        return cache.note("PAYMENT_DIGEST", 0L, InsightPrompts.PAYMENT_DIGEST, facts, DIGEST_TOKENS);
    }

    /** Moderators: open complaints and problem reports in the order to handle them, with related cases grouped. */
    public AiInsightResponse caseDigest() {
        List<Map<String, Object>> complaints = signals.openComplaints();
        List<Map<String, Object>> problems = signals.openProblemReports();
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("counts", Map.of("openComplaints", complaints.size(), "openProblemReports", problems.size()));
        facts.put("complaints", complaints.stream().limit(TOP).toList());
        facts.put("problemReports", problems.stream().limit(TOP).toList());
        facts.put("returnsDisputedBySeller", signals.disputedReturns());
        facts.put("openReportsByReason", signals.openReportsByReason());
        facts.put("buyersWithManyReturns", signals.buyersWithManyReturns());
        facts.put("buyersWithManyComplaints", signals.buyersWithManyClaims());
        facts.put("sellersWithRefundsOrLostComplaints", signals.sellersWithRefunds());
        return cache.note("CASE_DIGEST", 0L, InsightPrompts.CASE_DIGEST, facts, DIGEST_TOKENS);
    }

    /** Flags count most, then being blocked, then the amount (1 point per million). */
    static int transferScore(Withdrawal entry) {
        int score = 10 * entry.riskFlags().size();
        score += entry.blockedReason() != null ? 3 : 0;
        return score + (int) Math.min(20, entry.amount() / 1_000_000);
    }

    /** No bank number, account holder or email: the AI does not need them to spot patterns. */
    private static Map<String, Object> transferRow(Withdrawal entry, Instant now) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("withdrawalId", entry.id());
        row.put("status", entry.status());
        row.put("recipient", entry.name() + " (#" + entry.userId() + ")");
        row.put("amountVnd", entry.amount());
        row.put("waitingHours", Duration.between(entry.createdAt(), now).toHours() / 6 * 6);
        row.put("riskFlags", entry.riskFlags());
        row.put("blockedReason", entry.blockedReason());
        row.put("score", transferScore(entry));
        return row;
    }
}
