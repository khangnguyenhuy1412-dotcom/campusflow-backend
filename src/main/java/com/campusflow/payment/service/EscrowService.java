package com.campusflow.payment.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.service.QrCodeGenerator;
import com.campusflow.notification.entity.NotificationType;
import com.campusflow.notification.service.NotificationDraft;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentStatus;
import com.campusflow.payment.repository.PaymentRepository;
import com.campusflow.wallet.WalletQueries;
import com.campusflow.wallet.WalletService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EscrowService {
    private final JdbcTemplate db;
    private final PaymentRepository payments;
    private final NotificationService notifications;
    private final WalletService wallets;
    private final QrCodeGenerator qr;
    private static final Duration HOLD = Duration.ofHours(72);

    public record Info(String state, Instant reportedAt, Instant deliveredAt, Instant releaseAt, String note) {}
    public record Check(boolean received, String reference, String note) {}
    public record Row(long paymentId, long exchangeId, String ref, String title, String buyer, String seller,
                      long amount, String state, Instant reportedAt, Instant deliveredAt, Instant releaseAt,
                      String receipt, String reference, Long checkedBy, String note, Instant closedAt) {}

    private static Instant instant(ResultSet r, int index) throws SQLException {
        return WalletQueries.fromEpoch(r.getBigDecimal(index));
    }

    // All mutating paths take the exchange lock before reading the payment and escrow.
    public void lockExchange(long id) {
        if (db.queryForList("SELECT id FROM exchange_requests WHERE id=? FOR UPDATE",Long.class,id).isEmpty())
            throw ApiException.notFound("Không tìm thấy giao dịch.");
    }

    private Payment lockPayment(String ref) {
        var ids = db.queryForList("""
                SELECT p.exchange_request_id FROM payments p JOIN sim_escrows e ON e.payment_id=p.id
                WHERE p.txn_ref=?
                """,Long.class,ref);
        if (ids.isEmpty()) throw ApiException.notFound("Không tìm thấy lệnh trung gian.");
        lockExchange(ids.getFirst());
        // Serialize a transfer report with the nightly bulk expiry, which locks payments directly.
        db.queryForObject("SELECT id FROM payments WHERE txn_ref=? FOR UPDATE",Long.class,ref);
        return payments.findByTxnRef(ref).orElseThrow();
    }

    public Info info(long payment) {
        return db.query("""
                SELECT state,UNIX_TIMESTAMP(reported_at),UNIX_TIMESTAMP(delivered_at),UNIX_TIMESTAMP(release_at),note FROM sim_escrows WHERE payment_id=?
                """,(r,i) -> new Info(r.getString(1),instant(r,2),instant(r,3),
                instant(r,4),r.getString(5)),payment).stream().findFirst().orElse(null);
    }

    private void event(long id, Long actor, String action, String detail) {
        db.update("INSERT INTO sim_escrow_events(payment_id,actor_id,action,detail) VALUES (?,?,?,?)",
                id,actor,action,detail);
    }

    private void notify(Payment p, String message) {
        for (var user : List.of(p.getPayer(),p.getPayee())) {
            notifications.create(new NotificationDraft(user,NotificationType.ESCROW_UPDATED,
                    "Thanh toán trung gian",message,null,p.getExchangeRequest().getItem(),p.getExchangeRequest()));
        }
    }

    public void enroll(Payment p) {
        if (p.getAmount().stripTrailingZeros().scale()>0 || p.getAmount().signum()<=0)
            throw ApiException.badRequest("Thanh toán bằng số nguyên VNĐ.");
        db.update("INSERT INTO sim_escrows(payment_id,state) VALUES (?,'CREATED')",p.getId());
        event(p.getId(),p.getPayer().getId(),"CREATED",p.getTxnRef());
    }

    @Transactional(readOnly=true)
    public String qr(long user, String ref) {
        Payment p=payments.findByTxnRef(ref).filter(x -> x.isPayer(user))
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh."));
        Info e=info(p.getId());
        if (e==null || !"CREATED".equals(e.state()) || !p.getExpiresAt().isAfter(Instant.now()))
            throw ApiException.conflict("Mã không còn hiệu lực.");
        return qr.toPngDataUrl("CAMPUSFLOW-SIMULATION|SIM-CAMPUSFLOW|"+p.getTxnRef()+"|"+p.getAmount().longValueExact());
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void report(long user, String ref, Long receipt) {
        Payment p=lockPayment(ref);
        if (!p.isPayer(user)) throw ApiException.forbidden("Chỉ người mua được báo chuyển khoản.");
        if (p.getStatus()!=PaymentStatus.PENDING || !p.getExpiresAt().isAfter(Instant.now())
                || p.getExchangeRequest().getStatus()!=ExchangeStatus.ACCEPTED)
            throw ApiException.conflict("Phiên thanh toán đã đóng.");
        if (receipt!=null && db.queryForList("""
                SELECT id FROM evidence_files WHERE id=? AND uploaded_by=? AND exchange_request_id=?
                """,Long.class,receipt,user,p.getExchangeRequest().getId()).isEmpty())
            throw ApiException.badRequest("Biên lai không thuộc giao dịch này.");
        if (db.update("""
                UPDATE sim_escrows SET state='REPORTED',receipt_id=?,reported_at=CURRENT_TIMESTAMP(6)
                WHERE payment_id=? AND state='CREATED'
                """,receipt,p.getId())!=1) throw ApiException.conflict("Đã báo chuyển khoản.");
        event(p.getId(),user,"REPORTED",null);
        notify(p,"Đã báo chuyển khoản mô phỏng. Hãy chờ quản trị viên đối soát trước khi giao đồ.");
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void check(long actor, String ref, Check input) {
        WalletQueries.requireAdmin(db,actor);
        Payment p=lockPayment(ref);
        Info e=info(p.getId());
        if (p.isParticipant(actor)) throw ApiException.forbidden("Không thể tự duyệt giao dịch.");
        if (p.getStatus()!=PaymentStatus.PENDING || !Set.of("REPORTED","CANCEL_REVIEW").contains(e.state()))
            throw ApiException.conflict("Lệnh không còn chờ đối soát.");
        boolean cancelled="CANCEL_REVIEW".equals(e.state());
        String note=input.note()==null ? "" : input.note().strip();
        if (note.length()>240 || (!input.received() && note.isBlank())) throw ApiException.badRequest("Cần lý do, tối đa 240 ký tự.");
        String code=null;
        if (input.received()) {
            code=input.reference()==null ? "" : input.reference().strip().toUpperCase(Locale.ROOT);
            if (!code.matches("SIM-[A-Z0-9-]{4,32}")) throw ApiException.badRequest("Nhập mã thu mẫu SIM-xxxx.");
        }
        String state=input.received() ? "HELD" : "DECLINED";
        try {
            db.update("UPDATE sim_escrows SET checked_by=?,state=?,transfer_ref=?,note=? WHERE payment_id=?",
                    actor,state,code,note,p.getId());
        } catch (DuplicateKeyException ex) {
            throw ApiException.conflict("Mã thu đã dùng cho lệnh khác.");
        }
        event(p.getId(),actor,state,code==null ? note : code);
        if (!input.received()) {
            p.close(PaymentStatus.FAILED,Instant.now());
            notify(p,"Chưa ghi nhận tiền. Xem lý do ở chi tiết thanh toán trước khi thử lại.");
            return;
        }
        p.setPaidAt(Instant.now());
        p.setStatus(PaymentStatus.PAID);
        if (cancelled) distribute(p,true);
        else {
            if (p.getExchangeRequest().getStatus()!=ExchangeStatus.ACCEPTED)
                throw ApiException.conflict("Giao dịch không còn hiệu lực.");
            notify(p,"Đã xác nhận tiền mô phỏng. Hai bên có thể bàn giao bằng mã.");
        }
    }

    private record Active(long id,String state,String ref) {}

    private Active current(long exchange) {
        return db.query("""
                SELECT p.id,e.state,p.txn_ref FROM payments p JOIN sim_escrows e ON p.id=e.payment_id
                WHERE p.exchange_request_id=? AND p.status IN ('PENDING','PAID') FOR UPDATE
                """,(r,i) -> new Active(r.getLong(1),r.getString(2),r.getString(3)),exchange)
                .stream().findFirst().orElse(null);
    }

    public boolean reportDelivery(ExchangeRequest request, long seller) {
        Active a=current(request.getId());
        if (a==null || "CREATED".equals(a.state())) return false;
        if (!"HELD".equals(a.state())) throw ApiException.conflict("Chưa xác nhận thu tiền hoặc đã báo giao.");
        db.update("UPDATE sim_escrows SET state='DELIVERED',delivered_at=CURRENT_TIMESTAMP(6) WHERE payment_id=?",a.id());
        event(a.id(),seller,"DELIVERED",null);
        notify(payments.findByTxnRef(a.ref()).orElseThrow(),"Người bán báo đã giao. Người mua hãy kiểm tra hàng trước khi nhập mã.");
        return true;
    }

    public boolean hasCase(long exchange) {
        return !db.queryForList("""
                SELECT p.id FROM payments p JOIN sim_cases c ON c.payment_id=p.id
                WHERE p.exchange_request_id=? FOR UPDATE
                """,Long.class,exchange).isEmpty();
    }

    public boolean returning(long exchange) {
        return !db.queryForList("""
                SELECT p.id FROM payments p JOIN sim_cases c ON c.payment_id=p.id
                WHERE p.exchange_request_id=? AND c.stage IN ('RETURN','REFUSED')
                """,Long.class,exchange).isEmpty();
    }

    public void guardReview(long exchange) {
        if (hasCase(exchange)) throw ApiException.conflict("Hồ sơ đã được tiếp nhận. Chờ kết quả phân xử.");
    }

    public void beforeCode(long exchange) {
        guardReview(exchange);
        Active a=current(exchange);
        if (a!=null && "REPORTED".equals(a.state()))
            throw ApiException.conflict("Chờ đối soát chuyển khoản trước khi xác nhận bàn giao.");
    }

    public boolean reviewCancellation(ExchangeRequest request, long actor) {
        guardReview(request.getId());
        Active a=current(request.getId());
        if (a==null || !Set.of("DELIVERED","REVIEW").contains(a.state()) || request.isOwner(actor)) return false;
        if ("DELIVERED".equals(a.state())) {
            db.update("UPDATE sim_escrows SET state='REVIEW' WHERE payment_id=?",a.id());
            event(a.id(),actor,"REVIEW","Yêu cầu hủy sau khi báo giao");
            notify(payments.findByTxnRef(a.ref()).orElseThrow(),"Người mua yêu cầu hủy sau khi báo giao. Khoản tiền đang được giữ để kiểm tra.");
        }
        return true;
    }

    public void expired(Payment p) {
        db.update("UPDATE sim_escrows SET state='EXPIRED' WHERE payment_id=? AND state='CREATED'",p.getId());
    }

    public boolean handleEnd(Payment p, ExchangeRequest request, boolean completed) {
        Active a=current(request.getId());
        if (a==null || !p.getId().equals(a.id())) return false;
        if (p.getStatus()==PaymentStatus.PENDING) {
            if ("REPORTED".equals(a.state())) {
                if (completed) throw ApiException.conflict("Chờ đối soát thanh toán.");
                db.update("UPDATE sim_escrows SET state='CANCEL_REVIEW' WHERE payment_id=?",p.getId());
                event(p.getId(),null,"CANCEL_REVIEW",null);
                notify(p,"Đơn đã hủy. Chỉ hoàn ví sau khi admin đối soát được tiền vào.");
                return true;
            }
            expired(p);
            return false;
        }
        if ("REVIEW".equals(a.state())) guardReview(request.getId());
        if (!completed) {
            distribute(p,true);
        } else {
            if (!request.isHandoverVerified()) throw ApiException.conflict("Cần người mua xác nhận bằng mã.");
            db.update("UPDATE sim_escrows SET state='WAITING',release_at=FROM_UNIXTIME(?) WHERE payment_id=?",
                    request.getCompletedAt().plus(HOLD).getEpochSecond()+1,p.getId());
            event(p.getId(),p.getPayer().getId(),"WAITING",null);
            notify(p,"Đã xác nhận bàn giao. Tiền chờ giải ngân 72 giờ nếu không có khiếu nại.");
        }
        return true;
    }

    private void distribute(Payment p, boolean refund) {
        distribute(p,refund,false);
    }

    private void distribute(Payment p, boolean refund, boolean adjudicated) {
        if (p.getStatus()!=PaymentStatus.PAID) throw ApiException.conflict("Không có tiền đang giữ.");
        wallets.creditEscrow(p,refund,adjudicated);
        String state=refund ? "REFUNDED" : "RELEASED";
        db.update("UPDATE sim_escrows SET state=? WHERE payment_id=?",state,p.getId());
        p.close(refund ? PaymentStatus.REFUNDED : PaymentStatus.SETTLED,Instant.now());
        event(p.getId(),null,state,null);
        notify(p,refund ? "Đã hoàn tiền vào ví mô phỏng người mua." : "Đã giải ngân vào ví mô phỏng người bán.");
    }

    public boolean frozen(long exchange) {
        Active a=current(exchange);
        return a!=null && "FROZEN".equals(a.state());
    }

    public void caseNotice(Payment payment, String message) {
        notify(payment,message);
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void settleCase(Payment payment, boolean refund) {
        Active a=current(payment.getExchangeRequest().getId());
        if (a==null || a.id()!=payment.getId() || !Set.of("FROZEN","REVIEW").contains(a.state()))
            throw ApiException.conflict("Khoản tiền không còn bị giữ.");
        distribute(payment,refund,true);
        payments.flush(); // the exchange completion listener must not see this as a live payment
    }

    // Both complaint creation and automatic settlement hold the exchange lock.
    public void freeze(long exchange,long actor) {
        Active a=current(exchange);
        if (a!=null && "WAITING".equals(a.state())) {
            db.update("UPDATE sim_escrows SET state='FROZEN' WHERE payment_id=?",a.id());
            event(a.id(),actor,"FROZEN","Khiếu nại bàn giao");
        }
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void advance(String ref) {
        Payment p=lockPayment(ref);
        if (p.getStatus()!=PaymentStatus.PAID) return;
        Info e=info(p.getId());
        Instant now=Instant.now();
        if ("DELIVERED".equals(e.state())) {
            if (!now.isBefore(e.deliveredAt().plus(HOLD))) {
                db.update("UPDATE sim_escrows SET state='REVIEW' WHERE payment_id=?",p.getId());
                event(p.getId(),null,"REVIEW","Quá 72 giờ chưa xác nhận");
                notify(p,"Quá 72 giờ chưa có xác nhận. Tiền vẫn được giữ để kiểm tra.");
            } else if (!now.isBefore(e.deliveredAt().plus(Duration.ofHours(24))) &&
                    db.update("UPDATE sim_escrows SET reminded_at=CURRENT_TIMESTAMP WHERE payment_id=? AND reminded_at IS NULL",p.getId())==1) {
                event(p.getId(),null,"REMINDER",null);
                notify(p,"Sau 24 giờ vẫn chưa xác nhận bàn giao. Hãy kiểm tra hàng hoặc liên hệ hỗ trợ.");
            }
            return;
        }
        ExchangeRequest request=p.getExchangeRequest();
        if (!"WAITING".equals(e.state()) || e.releaseAt()==null || now.isBefore(e.releaseAt())
                || request.getStatus()!=ExchangeStatus.COMPLETED || !request.isHandoverVerified()
                || request.getCompletedAt()==null || now.isBefore(request.getCompletedAt().plus(HOLD))) return;
        if (!db.queryForList("SELECT id FROM disputes WHERE exchange_request_id=? FOR UPDATE",Long.class,request.getId()).isEmpty()) {
            freeze(request.getId(),p.getPayer().getId());
            return;
        }
        distribute(p,false);
    }

    public List<String> due() {
        return db.queryForList("""
                SELECT p.txn_ref FROM sim_escrows e JOIN payments p ON p.id=e.payment_id
                WHERE p.status='PAID' AND ((e.state='WAITING' AND e.release_at<=CURRENT_TIMESTAMP(6))
                OR (e.state='DELIVERED' AND (e.delivered_at<=CURRENT_TIMESTAMP(6)-INTERVAL 72 HOUR
                OR (e.reminded_at IS NULL AND e.delivered_at<=CURRENT_TIMESTAMP(6)-INTERVAL 24 HOUR))))
                ORDER BY e.payment_id
                """,String.class);
    }

    @Transactional(readOnly=true)
    public List<Row> list(long admin, String state, int page) {
        WalletQueries.requireAdmin(db,admin);
        if (page<0 || page>1000000) throw ApiException.badRequest("Trang không hợp lệ.");
        return db.query("""
                SELECT p.id,p.exchange_request_id,p.txn_ref,i.title,b.full_name,s.full_name,p.amount,e.state,
                    UNIX_TIMESTAMP(e.reported_at),UNIX_TIMESTAMP(e.delivered_at),UNIX_TIMESTAMP(e.release_at),
                    f.url,e.transfer_ref,e.checked_by,e.note,UNIX_TIMESTAMP(p.closed_at)
                FROM sim_escrows e JOIN payments p ON p.id=e.payment_id
                JOIN users b ON b.id=p.payer_id JOIN users s ON s.id=p.payee_id
                JOIN exchange_requests x ON x.id=p.exchange_request_id JOIN items i ON i.id=x.item_id
                LEFT JOIN evidence_files f ON f.id=e.receipt_id
                WHERE e.state NOT IN ('CREATED','EXPIRED') AND (? IS NULL OR e.state=?)
                ORDER BY (e.state IN ('REPORTED','CANCEL_REVIEW')) DESC,p.id DESC LIMIT 21 OFFSET ?
                """,(r,i) -> new Row(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getString(5),
                r.getString(6),r.getLong(7),r.getString(8),instant(r,9),instant(r,10),
                instant(r,11),r.getString(12),r.getString(13),r.getObject(14,Long.class),r.getString(15),
                instant(r,16)),state,state,page*20);
    }
}
