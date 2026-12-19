package com.campusflow.dispute.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.dto.DisputeDtos.DisputeResponse;
import com.campusflow.dispute.dto.DisputeDtos.EvidenceResponse;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.payment.repository.PaymentRepository;
import com.campusflow.wallet.WalletQueries;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class EscrowCaseQueries {
    private final JdbcTemplate db;
    private final PaymentRepository payments;
    private final DisputeRepository disputes;
    private final DisputeService service;

    public record Row(long paymentId, long exchangeId, String ref, String title, String buyer, String seller,
                      long amount, String state, String origin, String stage, Long claimedBy,
                      boolean buyerWaived, boolean sellerWaived, Long disputeId, String verdict, long buyerId, long sellerId) {}
    public record Entry(String action, String note, Long actor, Instant at) {}
    public record Detail(Row row, List<Entry> events, DisputeResponse dispute, List<EvidenceResponse> evidence) {}
    public record Totals(long active, long unanswered, long evidence, long proposed, long reviews, long returns, long frozen) {}
    public record Queue(Totals totals, List<Row> rows) {}

    private static final String FROM = """
            FROM sim_escrows e JOIN payments p ON p.id=e.payment_id
            JOIN exchange_requests x ON x.id=p.exchange_request_id JOIN items i ON i.id=x.item_id
            JOIN users b ON b.id=p.payer_id JOIN users s ON s.id=p.payee_id
            LEFT JOIN sim_cases c ON c.payment_id=p.id
            LEFT JOIN disputes d ON d.exchange_request_id=x.id
            """;
    private static final String ACTIVE = " e.state IN ('REVIEW','FROZEN') AND p.status='PAID' ";
    private static final String SELECT = """
            SELECT p.id,x.id,p.txn_ref,i.title,b.full_name,s.full_name,p.amount,e.state,
                   COALESCE(c.origin,e.state), COALESCE(c.stage,'NEW'),c.claimed_by,
                   c.buyer_waived,c.seller_waived,d.id,d.status,b.id,s.id
            """ + FROM;

    private List<Row> rows(boolean staff, String where, Object... args) {
        return db.query(SELECT + " WHERE " + where,(r,i) -> new Row(
                r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),
                r.getLong(7),r.getString(8),r.getString(9),
                !staff && "PROPOSED".equals(r.getString(10)) ? "TAKEN" : r.getString(10),
                staff ? r.getObject(11,Long.class) : null,r.getBoolean(12),r.getBoolean(13),
                r.getObject(14,Long.class),r.getString(15),r.getLong(16),r.getLong(17)),args);
    }

    public Queue queue(long actor, int page, boolean closed) {
        service.requireStaff(actor);
        if (page<0 || page>1000000) throw ApiException.badRequest("Trang không hợp lệ.");
        Totals totals=db.queryForObject("""
                SELECT COUNT(*),SUM(d.status='OPEN' AND d.seller_response IS NULL),
                       SUM(c.stage IN ('ASK_BUYER','ASK_SELLER','ASK_BOTH')),SUM(c.stage='PROPOSED'),
                       SUM(e.state='REVIEW'),SUM(c.stage IN ('RETURN','REFUSED')),SUM(p.amount)
                """ + FROM + " WHERE " + ACTIVE,(r,i) -> new Totals(r.getLong(1),r.getLong(2),r.getLong(3),
                r.getLong(4),r.getLong(5),r.getLong(6),r.getLong(7)));
        return new Queue(totals,rows(true,(closed ? "c.stage='DONE' ORDER BY p.closed_at DESC,p.id DESC"
                : ACTIVE+" ORDER BY p.id") + " LIMIT 21 OFFSET ?",page*20));
    }

    Row active(long exchange) {
        return rows(true,ACTIVE+" AND x.id=?",exchange).stream().findFirst()
                .orElseThrow(() -> ApiException.conflict("Không còn khoản tiền cần phân xử."));
    }

    public Detail detail(long exchange, long actor, boolean staff) {
        if (staff) service.requireStaff(actor);
        var found=rows(staff,"("+ACTIVE+" OR c.stage='DONE') AND x.id=? AND (? OR b.id=? OR s.id=?)",
                exchange,staff,actor,actor);
        if (found.isEmpty()) return null;
        Row row=found.getFirst();
        if (staff && (actor==row.buyerId() || actor==row.sellerId()))
            return detail(exchange,actor,false);
        var payment=payments.findById(row.paymentId()).orElseThrow();
        var complaint=disputes.findByExchangeRequestId(exchange);
        var evidence=service.evidenceOf(payment.getExchangeRequest(),complaint.map(d -> d.getCreatedAt()).orElse(null));
        var entries=db.query("""
                SELECT action,detail,actor_id,UNIX_TIMESTAMP(created_at) FROM sim_escrow_events WHERE payment_id=?
                AND (? OR action NOT IN ('PROPOSE_BUYER','PROPOSE_SELLER')) ORDER BY id
                """,(r,i) -> new Entry(r.getString(1),
                "HELD".equals(r.getString(1)) ? null : r.getString(2),
                staff ? r.getObject(3,Long.class) : null,WalletQueries.fromEpoch(r.getBigDecimal(4))),row.paymentId(),staff);
        return new Detail(row,entries,complaint.map(d -> DisputeResponse.from(d,evidence)).orElse(null),evidence);
    }
}
