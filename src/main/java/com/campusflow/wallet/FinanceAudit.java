package com.campusflow.wallet;

import com.campusflow.common.exception.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Read-only reconciliation. A warning never changes a deadline or authorizes a payout. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
public class FinanceAudit {
    private final JdbcTemplate db;

    public enum Source { PAYMENT, WITHDRAWAL, WALLET }
    public enum Filter { ALL, ALERT, FOLLOW_UP }
    public record Line(Source source, long id, String ref, String bankRef, Long exchangeId,
                       Long userId, long amount, long actual, String status, String state,
                       String issue, String followUp, Instant updatedAt) {}
    public record Report(long total, long alerts, long pending, List<Line> rows) {}
    public record Entry(String action, Long actor, Instant at, String note, Long walletId,
                        Long delta, Long heldDelta, Long availableAfter, Long heldAfter, Long withdrawalId) {}

    // V18 and the later simulation tables can inherit different MySQL collations.
    // Normalize only the projected strings, never the columns used to join the tables.
    // Only V33+ payments enrolled in simulation can produce a wallet credit.
    // The unique payment_id on the ledger prevents two credits for a single attempt.
    private static final String SOURCES = """
        WITH attempts AS (
            SELECT p.id,p.txn_ref,p.exchange_request_id,p.payer_id,p.payee_id,p.status,p.amount,p.created_at,
                   p.paid_at,p.closed_at,e.state,e.transfer_ref,e.release_at,e.delivered_at,e.checked_by,
                   c.stage,x.status deal_status,x.handover_verified,
                   SUM(p.status IN ('PAID','SETTLED','REFUNDED')) OVER (PARTITION BY p.exchange_request_id) funded,
                   (SELECT MAX(h.created_at) FROM sim_escrow_events h WHERE h.payment_id=p.id) last_event
            FROM sim_escrows e JOIN payments p ON p.id=e.payment_id
            JOIN exchange_requests x ON x.id=p.exchange_request_id
            LEFT JOIN sim_cases c ON c.payment_id=p.id
        ), orders AS (
            SELECT w.id,w.user_id,w.amount,w.status,w.reference_no,w.created_at,
                   SUM(l.available_delta) a,SUM(l.held_delta) h,MAX(l.created_at) last_event,
                   SUM(l.action=w.status) matching,SUM(l.action='PENDING') started,
                   SUM(l.user_id<>w.user_id OR l.payment_id IS NOT NULL) wrong_owner,
                   SUM(l.action='PENDING' AND (l.available_delta<>-w.amount OR l.held_delta<>w.amount)) bad_hold
            FROM sim_withdrawals w LEFT JOIN sim_wallet_events l ON l.withdrawal_id=w.id
            GROUP BY w.id
        ), balances AS (
            SELECT w.user_id,w.available,w.held,w.funded,
                   COALESCE(SUM(l.available_delta),0) a,COALESCE(SUM(l.held_delta),0) h,
                   COALESCE(SUM(IF(l.action='DEMO',l.available_delta,0)),0) demo,
                   COALESCE(SUM(IF(l.payment_id IS NOT NULL,l.available_delta,0)),0) credits,
                   MAX(l.created_at) last_event
            FROM sim_wallets w LEFT JOIN sim_wallet_events l ON l.user_id=w.user_id
            GROUP BY w.user_id
        ), payouts AS (
            SELECT user_id,SUM(IF(status='COMPLETED',amount,0)) paid,
                   SUM(IF(status IN ('PENDING','PROCESSING','REVIEW_REQUIRED'),amount,0)) reserved
            FROM orders GROUP BY user_id
        ), checks AS (
            SELECT 'PAYMENT' source,p.id,CONVERT(p.txn_ref USING utf8mb4) COLLATE utf8mb4_unicode_ci ref,
                   CONVERT(p.transfer_ref USING utf8mb4) COLLATE utf8mb4_unicode_ci bank_ref,p.exchange_request_id exchange_id,
                   CASE p.status WHEN 'SETTLED' THEN p.payee_id WHEN 'REFUNDED' THEN p.payer_id END user_id,
                   p.amount,COALESCE(l.available_delta,0) actual,
                   CONVERT(p.status USING utf8mb4) COLLATE utf8mb4_unicode_ci status,p.state,
                   CASE
                     WHEN p.funded>1 AND p.status IN ('PAID','SETTLED','REFUNDED') THEN 'MULTIPLE_ATTEMPTS'
                     WHEN p.status IN ('SETTLED','REFUNDED') AND l.id IS NULL THEN 'NO_CREDIT'
                     WHEN p.status NOT IN ('SETTLED','REFUNDED') AND l.id IS NOT NULL THEN 'UNEXPECTED_CREDIT'
                     WHEN l.user_id<>IF(p.status='SETTLED',p.payee_id,p.payer_id) THEN 'RECIPIENT'
                     WHEN l.available_delta<>p.amount OR l.held_delta<>0 THEN 'AMOUNT'
                     WHEN l.action<>CONCAT(IF(p.stage='DONE','CASE_','ESCROW_'),
                          IF(p.status='SETTLED','SALE','REFUND')) OR l.withdrawal_id IS NOT NULL THEN 'ENTRY'
                     WHEN p.status IN ('PAID','SETTLED','REFUNDED') AND
                          (p.transfer_ref IS NULL OR p.checked_by IS NULL OR p.paid_at IS NULL) THEN 'RECEIPT'
                     WHEN p.status='PAID' AND p.deal_status IN ('CANCELLED','REJECTED') THEN 'CLOSED_HELD'
                     WHEN p.state='WAITING' AND (p.release_at IS NULL OR p.deal_status<>'COMPLETED'
                          OR NOT p.handover_verified) THEN 'HANDOVER'
                     WHEN p.state='DELIVERED' AND p.delivered_at IS NULL THEN 'HANDOVER'
                     WHEN p.status<>CASE
                         WHEN p.state IN ('CREATED','REPORTED','CANCEL_REVIEW') THEN 'PENDING'
                         WHEN p.state IN ('HELD','DELIVERED','WAITING','FROZEN','REVIEW') THEN 'PAID'
                         WHEN p.state='DECLINED' THEN 'FAILED' WHEN p.state='EXPIRED' THEN 'EXPIRED'
                         WHEN p.state='RELEASED' THEN 'SETTLED' WHEN p.state='REFUNDED' THEN 'REFUNDED'
                         ELSE '?' END THEN 'STATE'
                     WHEN (p.stage='DONE')<>(p.status IN ('REFUNDED','SETTLED')) THEN 'CASE_STATE'
                   END issue,
                   CASE
                     WHEN p.state IN ('REVIEW','FROZEN','CANCEL_REVIEW') THEN 'REVIEW'
                     WHEN p.state='WAITING' AND p.release_at<NOW()-INTERVAL 5 MINUTE THEN 'OVERDUE'
                     WHEN p.state='DELIVERED' AND p.delivered_at<NOW()-INTERVAL 72 HOUR-INTERVAL 5 MINUTE THEN 'OVERDUE'
                     WHEN p.state='REPORTED' AND COALESCE(p.last_event,p.created_at)<NOW()-INTERVAL 24 HOUR THEN 'STALE'
                   END follow_up,
                   COALESCE(p.last_event,p.closed_at,p.created_at) updated_at
            FROM attempts p LEFT JOIN sim_wallet_events l ON l.payment_id=p.id
            UNION ALL
            SELECT 'WITHDRAWAL',o.id,CONCAT('W-',o.id),o.reference_no,NULL,o.user_id,
                   o.amount,COALESCE(-o.a,0),o.status,NULL,
                   CASE
                     WHEN o.last_event IS NULL OR o.started<>1 OR o.matching<>1 THEN 'MISSING_STEP'
                     WHEN o.wrong_owner>0 THEN 'RECIPIENT'
                     WHEN o.bad_hold>0 OR o.h<>IF(o.status IN ('PENDING','PROCESSING','REVIEW_REQUIRED'),o.amount,0)
                          OR o.a+o.h<>IF(o.status='COMPLETED',-o.amount,0) THEN 'AMOUNT'
                     WHEN (o.status='COMPLETED')<>(o.reference_no IS NOT NULL) THEN 'PAYOUT_REF'
                   END,
                   CASE WHEN o.status='REVIEW_REQUIRED' THEN 'REVIEW'
                        WHEN o.status IN ('PENDING','PROCESSING') AND
                             COALESCE(o.last_event,o.created_at)<NOW()-INTERVAL 24 HOUR THEN 'STALE' END,
                   COALESCE(o.last_event,o.created_at)
            FROM orders o
            UNION ALL
            SELECT 'WALLET',b.user_id,CONCAT('U-',b.user_id),NULL,NULL,b.user_id,
                   b.a+b.h,b.available+b.held,'BALANCE',NULL,
                   CASE WHEN b.a<>b.available OR b.h<>b.held OR b.held<>COALESCE(o.reserved,0)
                        OR b.available+b.held+COALESCE(o.paid,0)<>b.demo+b.credits
                        OR b.funded*500000<>b.demo THEN 'BALANCE' END,NULL,b.last_event
            FROM balances b LEFT JOIN payouts o ON o.user_id=b.user_id
        ), found AS (
            SELECT * FROM checks
            WHERE (?='' OR ref=? OR bank_ref=? OR CONCAT('#',exchange_id)=?)
        )
        """;

    private static int offset(int page) {
        if (page<0 || page>1_000_000) throw ApiException.badRequest("Trang không hợp lệ.");
        return page*20;
    }

    public Report report(long admin, String search, Filter filter, int page) {
        WalletQueries.requireAdmin(db,admin);
        String ref=search.strip().toUpperCase(Locale.ROOT);
        if (!ref.matches("[A-Z0-9#-]{0,40}")) throw ApiException.badRequest("Mã tra cứu không hợp lệ.");
        String condition=switch (filter) {
            case ALL -> "1=1";
            case ALERT -> "issue IS NOT NULL";
            case FOLLOW_UP -> "follow_up IS NOT NULL";
        };
        return db.query(SOURCES + """
                SELECT totals.*,records.*,UNIX_TIMESTAMP(records.updated_at) updated_epoch
                FROM (SELECT COUNT(*) total,COUNT(issue) alerts,COUNT(follow_up) pending FROM found) totals
                LEFT JOIN (SELECT * FROM found WHERE %s
                    ORDER BY (issue IS NOT NULL) DESC,(follow_up IS NOT NULL) DESC,
                             updated_at DESC,source,id DESC LIMIT 20 OFFSET ?) records ON TRUE
                ORDER BY (issue IS NOT NULL) DESC,(follow_up IS NOT NULL) DESC,updated_at DESC,source,id DESC
                """.formatted(condition),rs -> {
            rs.next(); // totals always returns a row, even for an empty page
            long total=rs.getLong("total"), alerts=rs.getLong("alerts"), pending=rs.getLong("pending");
            var rows=new java.util.ArrayList<Line>();
            do {
                if (rs.getString("source")==null) break;
                rows.add(new Line(Source.valueOf(rs.getString("source")),rs.getLong("id"),rs.getString("ref"),
                        rs.getString("bank_ref"),rs.getObject("exchange_id",Long.class),rs.getObject("user_id",Long.class),
                        rs.getLong("amount"),rs.getLong("actual"),rs.getString("status"),rs.getString("state"),
                        rs.getString("issue"),rs.getString("follow_up"),WalletQueries.fromEpoch(rs.getBigDecimal("updated_epoch"))));
            } while (rs.next());
            return new Report(total,alerts,pending,rows);
        },ref,ref,ref,ref,offset(page));
    }

    public List<Entry> timeline(long admin, Source source, long id, int page) {
        WalletQueries.requireAdmin(db,admin);
        String ledger="""
                SELECT l.action,l.actor_id,UNIX_TIMESTAMP(l.created_at) event_epoch,l.detail,l.user_id,l.available_delta,l.held_delta,
                       l.available_after,l.held_after,l.withdrawal_id,1 kind,l.id
                FROM sim_wallet_events l WHERE
                """;
        String sql=switch (source) {
            case PAYMENT -> """
                    SELECT CONVERT(action USING utf8mb4) COLLATE utf8mb4_unicode_ci action,actor_id,UNIX_TIMESTAMP(created_at) event_epoch,
                           CONVERT(detail USING utf8mb4) COLLATE utf8mb4_unicode_ci detail,NULL,NULL,NULL,NULL,NULL,NULL,0 kind,id
                    FROM sim_escrow_events WHERE payment_id=?
                    UNION ALL
                    """ + ledger + " payment_id=?";
            case WALLET -> ledger + " user_id=?";
            case WITHDRAWAL -> ledger + " withdrawal_id=?";
        };
        int start=offset(page);
        Object[] args=source==Source.PAYMENT ? new Object[]{id,id,start} : new Object[]{id,start};
        return db.query(sql+" ORDER BY event_epoch DESC,kind DESC,id DESC LIMIT 21 OFFSET ?",
                (r,i) -> new Entry(r.getString(1),r.getObject(2,Long.class),WalletQueries.fromEpoch(r.getBigDecimal("event_epoch")),
                        r.getString(4),r.getObject(5,Long.class),r.getObject(6,Long.class),r.getObject(7,Long.class),
                        r.getObject(8,Long.class),r.getObject(9,Long.class),r.getObject(10,Long.class)),args);
    }
}
