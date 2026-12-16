package com.campusflow.insight;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Patterns across all payments and cases, computed with SQL aggregates so they stay cheap however much
 * data there is. Only these compact results (names and user ids, never bank numbers or emails) are shown
 * to staff and to the AI. Every signal is a reason to look closer, not proof of anything.
 */
@Component
public class RiskSignals {

    static final int MIN_REPEAT_DEALS = 3;
    static final int QUICK_MINUTES = 30;
    static final int LIMIT = 10;

    private final JdbcTemplate jdbc;

    public RiskSignals(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Money by payment status, plus the last 30 days. */
    public Map<String, Object> paymentOverview() {
        Map<String, Object> data = new LinkedHashMap<>();
        Map<String, Object> byStatus = new LinkedHashMap<>();
        jdbc.query("SELECT status, COUNT(*) n, COALESCE(SUM(COALESCE(paid_amount, amount)), 0) total FROM payments GROUP BY status ORDER BY status",
                rs -> {
                    byStatus.put(rs.getString("status"), Map.of("count", rs.getLong("n"), "totalVnd", rs.getLong("total")));
                });
        data.put("byStatus", byStatus);
        data.put("last30Days", jdbc.queryForMap("""
                SELECT COUNT(*) AS paidPayments,
                       COALESCE(SUM(paid_amount), 0) AS paidVnd,
                       SUM(status IN ('REFUND_PENDING', 'REFUNDED')) AS refunds
                FROM payments WHERE paid_at >= NOW() - INTERVAL 30 DAY"""));
        return data;
    }

    /** Several users who would be paid into the same bank account. */
    public List<Map<String, Object>> sharedBankAccounts() {
        return jdbc.queryForList("""
                SELECT GROUP_CONCAT(CONCAT(u.full_name, ' (#', u.id, ')') ORDER BY u.id SEPARATOR ', ') AS users,
                       COUNT(*) AS accounts
                FROM payout_accounts a JOIN users u ON u.id = a.user_id
                GROUP BY a.account_number HAVING COUNT(*) > 1 LIMIT ?""", LIMIT);
    }

    /** The same buyer and seller paying each other again and again, often completed within minutes. */
    public List<Map<String, Object>> repeatedPairs() {
        return jdbc.queryForList("""
                SELECT CONCAT(b.full_name, ' (#', b.id, ')') AS buyer, CONCAT(s.full_name, ' (#', s.id, ')') AS seller,
                       COUNT(*) AS paidDeals, SUM(p.amount) AS totalVnd,
                       SUM(e.completed_at IS NOT NULL AND TIMESTAMPDIFF(MINUTE, p.paid_at, e.completed_at) <= ?) AS completedWithin30Min,
                       SUM(e.receiver_confirmed = 0 AND e.status = 'COMPLETED') AS autoCompleted
                FROM payments p
                JOIN exchange_requests e ON e.id = p.exchange_request_id
                JOIN users b ON b.id = p.payer_id JOIN users s ON s.id = p.payee_id
                WHERE p.paid_at IS NOT NULL
                GROUP BY p.payer_id, p.payee_id HAVING COUNT(*) >= ?
                ORDER BY paidDeals DESC LIMIT ?""", QUICK_MINUTES, MIN_REPEAT_DEALS, LIMIT);
    }

    /** Sellers whose buyers often get their money back or win complaints. */
    public List<Map<String, Object>> sellersWithRefunds() {
        return jdbc.queryForList("""
                SELECT CONCAT(u.full_name, ' (#', u.id, ')') AS seller,
                       COUNT(*) AS paidSales,
                       SUM(p.status IN ('REFUND_PENDING', 'REFUNDED')) AS refunds,
                       (SELECT COUNT(*) FROM disputes d JOIN exchange_requests e ON e.id = d.exchange_request_id
                          JOIN items i ON i.id = e.item_id WHERE i.user_id = u.id AND d.status = 'RESOLVED_FOR_BUYER') AS complaintsLost,
                       (SELECT COUNT(*) FROM support_tickets t JOIN exchange_requests e ON e.id = t.related_exchange_id
                          JOIN items i ON i.id = e.item_id WHERE i.user_id = u.id AND t.user_id <> u.id AND t.category IS NOT NULL) AS problemReportsByBuyers
                FROM payments p JOIN users u ON u.id = p.payee_id
                WHERE p.paid_at IS NOT NULL
                GROUP BY u.id
                HAVING refunds >= 2 OR complaintsLost >= 2
                ORDER BY complaintsLost DESC, refunds DESC LIMIT ?""", LIMIT);
    }

    /** Buyers who often complain or ask for refunds, and how often they turned out to be right. */
    public List<Map<String, Object>> buyersWithManyClaims() {
        return jdbc.queryForList("""
                SELECT CONCAT(u.full_name, ' (#', u.id, ')') AS buyer,
                       COUNT(*) AS complaints,
                       SUM(d.status = 'RESOLVED_FOR_BUYER') AS won,
                       SUM(d.status = 'RESOLVED_FOR_SELLER') AS rejected,
                       SUM(d.status = 'OPEN') AS open
                FROM disputes d JOIN exchange_requests e ON e.id = d.exchange_request_id JOIN users u ON u.id = e.requester_id
                GROUP BY u.id HAVING complaints >= 3 OR rejected >= 2
                ORDER BY rejected DESC, complaints DESC LIMIT ?""", LIMIT);
    }

    /** Receivers who send many items back (at least 3 in 30 days): worth a look, never blocked automatically. */
    public List<Map<String, Object>> buyersWithManyReturns() {
        return jdbc.queryForList("""
                SELECT CONCAT(u.full_name, ' (#', u.id, ')') AS buyer,
                       COUNT(*) AS returnsLast30Days,
                       (SELECT COUNT(*) FROM exchange_requests r WHERE r.requester_id = u.id
                          AND (r.delivered_at IS NOT NULL OR r.completed_at IS NOT NULL)) AS itemsReceivedOrReturned,
                       SUM(e.return_disputed_at IS NOT NULL) AS returnsDisputedBySeller,
                       (SELECT COUNT(*) FROM user_staff_notes n WHERE n.user_id = u.id) AS staffNotes
                FROM exchange_requests e JOIN users u ON u.id = e.requester_id
                WHERE e.return_requested_at >= NOW() - INTERVAL 30 DAY
                GROUP BY u.id HAVING COUNT(*) >= 3
                ORDER BY returnsLast30Days DESC LIMIT ?""", LIMIT);
    }

    /** Returns the seller says came back wrong: staff compare both sides' photos (oldest first). */
    public List<Map<String, Object>> disputedReturns() {
        return jdbc.queryForList("""
                SELECT e.id AS dealId, i.title AS item, e.return_reason AS returnReason,
                       CONCAT(b.full_name, ' (#', b.id, ')') AS buyer, CONCAT(s.full_name, ' (#', s.id, ')') AS seller,
                       TIMESTAMPDIFF(HOUR, e.return_disputed_at, NOW()) AS ageHours,
                       (SELECT COALESCE(SUM(p.amount), 0) FROM payments p WHERE p.exchange_request_id = e.id
                          AND p.status = 'PAID') AS moneyHeldVnd,
                       (SELECT COUNT(*) FROM evidence_files f WHERE f.exchange_request_id = e.id AND f.uploaded_by = b.id) AS buyerEvidence,
                       (SELECT COUNT(*) FROM evidence_files f WHERE f.exchange_request_id = e.id AND f.uploaded_by = s.id) AS sellerEvidence
                FROM exchange_requests e JOIN items i ON i.id = e.item_id
                JOIN users b ON b.id = e.requester_id JOIN users s ON s.id = i.user_id
                WHERE e.status = 'ACCEPTED' AND e.return_disputed_at IS NOT NULL
                ORDER BY e.return_disputed_at LIMIT ?""", LIMIT);
    }

    /** Open complaints with what is at stake and the history of both sides, most urgent first. */
    public List<Map<String, Object>> openComplaints() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT d.id AS complaintId, e.id AS dealId, d.reason, i.title AS item,
                       TIMESTAMPDIFF(HOUR, d.created_at, NOW()) AS ageHours,
                       d.seller_response IS NOT NULL AS sellerAnswered,
                       CONCAT(b.full_name, ' (#', b.id, ')') AS buyer, CONCAT(s.full_name, ' (#', s.id, ')') AS seller,
                       (SELECT COALESCE(SUM(p.amount), 0) FROM payments p WHERE p.exchange_request_id = e.id
                          AND p.status IN ('PAID', 'RELEASE_PENDING', 'REFUND_PENDING')) AS moneyHeldVnd,
                       (SELECT COUNT(*) FROM evidence_files f WHERE f.exchange_request_id = e.id) AS evidenceFiles,
                       (SELECT COUNT(*) FROM disputes d2 JOIN exchange_requests e2 ON e2.id = d2.exchange_request_id
                          JOIN items i2 ON i2.id = e2.item_id WHERE i2.user_id = s.id AND d2.status = 'RESOLVED_FOR_BUYER') AS sellerComplaintsLost,
                       (SELECT COUNT(*) FROM disputes d3 JOIN exchange_requests e3 ON e3.id = d3.exchange_request_id
                          WHERE e3.requester_id = b.id AND d3.status = 'RESOLVED_FOR_SELLER') AS buyerComplaintsRejected
                FROM disputes d
                JOIN exchange_requests e ON e.id = d.exchange_request_id
                JOIN items i ON i.id = e.item_id
                JOIN users b ON b.id = e.requester_id JOIN users s ON s.id = i.user_id
                WHERE d.status = 'OPEN'""");
        rows.forEach(row -> row.put("priorityScore", complaintScore(row)));
        return sorted(rows);
    }

    /** Open problem reports about deals (the "Báo vấn đề" button), with money at stake. */
    public List<Map<String, Object>> openProblemReports() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT t.id AS conversationId, e.id AS dealId, t.category, e.status AS dealStatus,
                       TIMESTAMPDIFF(HOUR, t.created_at, NOW()) AS ageHours,
                       CONCAT(u.full_name, ' (#', u.id, ')') AS reportedBy,
                       IF(e.requester_id = u.id, 'buyer', 'seller') AS reporterRole,
                       (SELECT COALESCE(SUM(p.amount), 0) FROM payments p WHERE p.exchange_request_id = e.id
                          AND p.status IN ('PAID', 'RELEASE_PENDING', 'REFUND_PENDING')) AS moneyHeldVnd,
                       NOT EXISTS (SELECT 1 FROM support_messages m WHERE m.ticket_id = t.id AND m.from_staff = 1) AS noStaffReplyYet
                FROM support_tickets t
                JOIN exchange_requests e ON e.id = t.related_exchange_id
                JOIN users u ON u.id = t.user_id
                WHERE t.status = 'OPEN' AND t.category IS NOT NULL""");
        rows.forEach(row -> row.put("priorityScore", problemScore(row)));
        return sorted(rows);
    }

    /** Open user reports by reason (the urgent kinds first). */
    public List<Map<String, Object>> openReportsByReason() {
        return jdbc.queryForList("""
                SELECT reason, COUNT(*) AS open, MIN(id) AS oldestReportId,
                       MAX(TIMESTAMPDIFF(HOUR, created_at, NOW())) AS oldestAgeHours
                FROM reports WHERE status = 'OPEN'
                GROUP BY reason
                ORDER BY FIELD(reason, 'COUNTERFEIT', 'HARASSMENT', 'SCAM', 'REVIEW_EXTORTION') DESC, open DESC""");
    }

    // ------------------------------------------------------------------ scores (simple and explainable on purpose)

    /** Money held counts most (1 point per 100k, max 30), then waiting time, then a seller who lost complaints before. */
    static int complaintScore(Map<String, Object> row) {
        long money = number(row, "moneyHeldVnd");
        long age = number(row, "ageHours");
        int score = (int) Math.min(30, money / 100_000) + (int) Math.min(24, age / 6);
        score += 10 * (int) Math.min(3, number(row, "sellerComplaintsLost"));
        score += truthy(row.get("sellerAnswered")) ? 0 : 5;
        score -= 5 * (int) Math.min(2, number(row, "buyerComplaintsRejected"));
        return Math.max(score, 0);
    }

    static int problemScore(Map<String, Object> row) {
        long money = number(row, "moneyHeldVnd");
        long age = number(row, "ageHours");
        int score = (int) Math.min(30, money / 100_000) + (int) Math.min(24, age / 6);
        score += truthy(row.get("noStaffReplyYet")) ? 10 : 0;
        return score;
    }

    private static List<Map<String, Object>> sorted(List<Map<String, Object>> rows) {
        List<Map<String, Object>> copy = new ArrayList<>(rows);
        copy.sort((a, b) -> Integer.compare((Integer) b.get("priorityScore"), (Integer) a.get("priorityScore")));
        return copy;
    }

    private static long number(Map<String, Object> row, String key) {
        return row.get(key) instanceof Number n ? n.longValue() : 0;
    }

    private static boolean truthy(Object value) {
        return value instanceof Boolean b ? b : value instanceof Number n && n.intValue() != 0;
    }
}
