package com.campusflow.insight;

import com.campusflow.payment.dto.PayoutQueueEntry;
import com.campusflow.payment.service.PayoutService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Overviews of whole queues for staff: every payment waiting for a transfer, every open complaint and
 * problem report. Patterns are found with SQL over all data and ranked with simple, explainable scores;
 * the AI only reads the top of that list and writes a worklist. Staff still open each case and decide.
 */
@Service
public class RiskDigestService {

    static final int TOP = 20;
    /** Vietnamese worklists over many cases need room; a cut-off note is worse than a slightly longer one. */
    static final int DIGEST_TOKENS = 3000;

    private final RiskSignals signals;
    private final PayoutService payoutService;
    private final InsightCache cache;

    public RiskDigestService(RiskSignals signals, PayoutService payoutService, InsightCache cache) {
        this.signals = signals;
        this.payoutService = payoutService;
        this.cache = cache;
    }

    /** Admins: what to check before transferring money, and patterns across all payments. */
    public AiInsightResponse paymentDigest() {
        Instant now = Instant.now();
        List<PayoutQueueEntry> payouts = payoutService.queue(false);
        List<PayoutQueueEntry> refunds = payoutService.queue(true);
        List<PayoutQueueEntry> all = new ArrayList<>(payouts);
        all.addAll(refunds);

        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("overview", signals.paymentOverview());
        facts.put("queue", Map.of(
                "payoutsWaiting", payouts.size(),
                "payoutsVnd", total(payouts),
                "refundsWaiting", refunds.size(),
                "refundsVnd", total(refunds),
                "blocked", all.stream().filter(entry -> entry.blockedReason() != null).count(),
                "withRiskFlags", all.stream().filter(entry -> !entry.riskFlags().isEmpty()).count()));
        facts.put("riskiestTransfers", all.stream()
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
    static int transferScore(PayoutQueueEntry entry) {
        int score = 10 * entry.riskFlags().size();
        score += entry.blockedReason() != null ? 3 : 0;
        BigDecimal amount = entry.transferAmount() == null ? BigDecimal.ZERO : entry.transferAmount();
        return score + Math.min(20, amount.divide(BigDecimal.valueOf(1_000_000)).intValue());
    }

    /** No bank number, account holder or email: the AI does not need them to spot patterns. */
    private static Map<String, Object> transferRow(PayoutQueueEntry entry, Instant now) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("paymentId", entry.paymentId());
        row.put("dealId", entry.exchangeRequestId());
        row.put("kind", entry.refund() ? "refund to buyer" : "payout to seller");
        row.put("recipient", entry.recipientName() + " (#" + entry.recipientId() + ")");
        row.put("amountVnd", entry.transferAmount());
        row.put("item", entry.itemTitle());
        row.put("waitingHours", entry.paidAt() == null ? null : Duration.between(entry.paidAt(), now).toHours() / 6 * 6);
        row.put("riskFlags", entry.riskFlags());
        row.put("blockedReason", entry.blockedReason());
        row.put("openProblems", entry.openProblems());
        row.put("score", transferScore(entry));
        return row;
    }

    private static BigDecimal total(List<PayoutQueueEntry> entries) {
        return entries.stream().map(PayoutQueueEntry::transferAmount).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
