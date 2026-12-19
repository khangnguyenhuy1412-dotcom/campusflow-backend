package com.campusflow.dispute.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.common.util.Hashing;
import com.campusflow.dispute.entity.Dispute;
import com.campusflow.dispute.entity.DisputeStatus;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.dispute.service.EscrowCaseQueries.Row;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.repository.PaymentRepository;
import com.campusflow.payment.service.EscrowService;
import com.campusflow.wallet.WalletQueries;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(isolation=Isolation.READ_COMMITTED)
public class EscrowCaseService {
    private final JdbcTemplate db;
    private final EscrowCaseQueries queries;
    private final EscrowService escrow;
    private final ExchangeService exchanges;
    private final PaymentRepository payments;
    private final DisputeRepository disputes;
    private final DisputeService complaints;
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final String ALPHABET="ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    public enum StaffAction {
        TAKE, ASK_BUYER, ASK_SELLER, ASK_BOTH, PROPOSE_BUYER, PROPOSE_SELLER,
        PAY_SELLER, NOT_DELIVERED, REQUIRE_RETURN, WAIVED_REFUND, VERIFY_RETURN
    }
    public enum PartyAction { REPLY, WAIVE, ISSUE, CONFIRM, REFUSAL }
    public record Command(StaffAction action, String note, Long confirmAmount) {}
    public record Reply(PartyAction action, String text) {}
    public record Result(String code, boolean invalid) {}
    private record Case(ExchangeRequest deal, Payment payment, Row row, Dispute dispute) {
        long id() { return row.paymentId(); }
        boolean review() { return "REVIEW".equals(row.origin()); }
        boolean returning() { return Set.of("RETURN","REFUSED").contains(row.stage()); }
    }

    private Case lock(long exchange, long actor, boolean staff) {
        var deal=exchanges.lockForCase(exchange);
        if (staff && deal.isParticipant(actor)) throw ApiException.forbidden("Không tự xử lý giao dịch của mình.");
        if (!staff && !deal.isParticipant(actor)) throw ApiException.notFound("Không tìm thấy hồ sơ.");
        Row row=queries.active(exchange);
        var payment=payments.findById(row.paymentId()).orElseThrow();
        var dispute=disputes.findByExchangeRequestId(exchange).orElse(null);
        if ("FROZEN".equals(row.origin()) && dispute==null) throw ApiException.conflict("Thiếu khiếu nại.");
        return new Case(deal,payment,row,dispute);
    }

    private static String reason(String text) {
        if (text==null || text.strip().length()<5 || text.strip().length()>240)
            throw ApiException.badRequest("Nhập nội dung từ 5 đến 240 ký tự.");
        return text.strip();
    }

    private void log(Case c, long actor, String action, String note, String notice) {
        db.update("INSERT INTO sim_escrow_events(payment_id,actor_id,action,detail) VALUES (?,?,?,?)",
                c.id(),actor,action,note);
        if (notice!=null) escrow.caseNotice(c.payment(),notice);
    }

    private void stage(Case c, String next) {
        db.update("UPDATE sim_cases SET stage=? WHERE payment_id=?",next,c.id());
    }

    private static void require(boolean valid) {
        if (!valid) throw ApiException.conflict("Thao tác không phù hợp với trạng thái hồ sơ. Hãy tải lại.");
    }

    public void staff(long exchange, long actor, Command input) {
        complaints.requireStaff(actor);
        if (input.action()==null) throw ApiException.badRequest("Thiếu thao tác.");
        Case c=lock(exchange,actor,true);
        StaffAction action=input.action();
        if (action==StaffAction.TAKE) {
            require(c.row().claimedBy()==null);
            db.update("INSERT INTO sim_cases(payment_id,origin,claimed_by,stage) VALUES (?,?,?,'TAKEN')",
                    c.id(),c.row().origin(),actor);
            log(c,actor,"TAKE",null,"Ban quản trị đã tiếp nhận hồ sơ. Tiền vẫn được giữ.");
            return;
        }
        require(c.row().claimedBy()!=null);
        String note=reason(input.note());
        switch (action) {
            case ASK_BUYER, ASK_SELLER, ASK_BOTH -> {
                if (!c.returning()) stage(c,action.name());
                log(c,actor,action.name(),note,"Có yêu cầu bổ sung bằng chứng. Xem chi tiết giao dịch.");
            }
            case PROPOSE_BUYER, PROPOSE_SELLER -> {
                require(!c.returning());
                stage(c,"PROPOSED");
                log(c,actor,action.name(),note,null);
            }
            default -> decide(c,actor,action,note,input.confirmAmount());
        }
    }

    private void decide(Case c, long actor, StaffAction action, String note, Long amount) {
        WalletQueries.requireAdmin(db,actor);
        require(amount!=null && amount==c.row().amount());
        boolean refund=action!=StaffAction.PAY_SELLER;
        // A pre-migration verdict can only be executed in the original direction.
        if (c.dispute()!=null && !c.dispute().isOpen())
            require(refund==(c.dispute().getStatus()==DisputeStatus.RESOLVED_FOR_BUYER));
        if (c.returning()) {
            require((action==StaffAction.VERIFY_RETURN && "REFUSED".equals(c.row().stage())) ||
                    action==StaffAction.WAIVED_REFUND ||
                    action==StaffAction.PAY_SELLER);
        }
        switch (action) {
            case NOT_DELIVERED -> require(c.review() && !c.deal().isHandoverVerified());
            case WAIVED_REFUND -> require(c.row().buyerWaived() && c.row().sellerWaived());
            case REQUIRE_RETURN -> {
                require(!c.returning());
                db.update("""
                        UPDATE sim_cases SET stage='RETURN',decided_by=?,decision_note=?,
                            evidence_cutoff=(SELECT COALESCE(MAX(id),0) FROM evidence_files WHERE exchange_request_id=?)
                        WHERE payment_id=?
                        """,
                        actor,note,c.deal().getId(),c.id());
                log(c,actor,action.name(),note,"Đã duyệt hoàn tiền có điều kiện. Hãy trả hàng và xác nhận bằng mã trả hàng.");
                return;
            }
            case VERIFY_RETURN -> require("REFUSED".equals(c.row().stage()) && hasReturnProof(c));
            case PAY_SELLER -> {}
            default -> throw ApiException.badRequest("Quyết định không hợp lệ.");
        }
        log(c,actor,action.name(),note,null);
        finish(c,actor,refund,note);
    }

    private void finish(Case c, long admin, boolean refund, String note) {
        db.update("""
                UPDATE sim_cases SET stage='DONE',return_hash=NULL,return_until=NULL,decided_by=?,decision_note=?
                WHERE payment_id=?
                """,admin,note,c.id());
        if (c.dispute()!=null && c.dispute().isOpen())
            complaints.recordDecision(admin,c.dispute(),refund,note);
        escrow.settleCase(c.payment(),refund);
        if (c.review()) exchanges.finishReview(c.deal(),admin,refund);
    }

    public Result party(long exchange, long actor, Reply input) {
        if (input.action()==null) throw ApiException.badRequest("Thiếu thao tác.");
        Case c=lock(exchange,actor,false);
        boolean buyer=c.payment().isPayer(actor);
        String side=buyer ? "BUYER" : "SELLER";
        require(c.row().claimedBy()!=null);
        switch (input.action()) {
            case REPLY -> {
                String stage=c.row().stage();
                if (stage.equals("ASK_"+side)) stage(c,"TAKEN");
                if (stage.equals("ASK_BOTH")) stage(c,buyer ? "ASK_SELLER" : "ASK_BUYER");
                log(c,actor,side+"_REPLY",reason(input.text()),"Có phản hồi mới trong hồ sơ trung gian.");
            }
            case WAIVE -> {
                require(!(buyer ? c.row().buyerWaived() : c.row().sellerWaived()));
                db.update(buyer ? "UPDATE sim_cases SET buyer_waived=TRUE WHERE payment_id=?"
                        : "UPDATE sim_cases SET seller_waived=TRUE WHERE payment_id=?",c.id());
                log(c,actor,side+"_WAIVE",null,"Một bên đồng ý hoàn tiền không cần trả hàng. Chưa có tiền được chuyển.");
            }
            case ISSUE -> {
                require(buyer && c.returning());
                StringBuilder code=new StringBuilder();
                for (int i=0;i<8;i++) code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
                db.update("""
                        UPDATE sim_cases SET return_hash=?,return_until=NOW(6)+INTERVAL 10 MINUTE,attempts=0
                        WHERE payment_id=?
                        """,Hashing.sha256Hex(code.toString()),c.id());
                log(c,actor,"ISSUE",null,null);
                return new Result(code.toString(),false);
            }
            case CONFIRM -> {
                require(!buyer && c.returning());
                return confirm(c,actor,input.text());
            }
            case REFUSAL -> {
                require(buyer && "RETURN".equals(c.row().stage()));
                if (!hasReturnProof(c)) throw ApiException.conflict("Cần tải bằng chứng trả hàng mới trước khi báo.");
                stage(c,"REFUSED");
                log(c,actor,"REFUSAL",reason(input.text()),"Có báo cáo người bán từ chối nhận lại. Chờ admin kiểm tra.");
            }
        }
        return new Result(null,false);
    }

    private boolean hasReturnProof(Case c) {
        return !db.queryForList("""
                SELECT f.id FROM evidence_files f JOIN sim_cases e ON e.payment_id=?
                WHERE f.exchange_request_id=? AND f.uploaded_by=?
                  AND f.id>e.evidence_cutoff LIMIT 1
                """,Long.class,c.id(),c.deal().getId(),c.payment().getPayer().getId()).isEmpty();
    }

    private Result confirm(Case c, long seller, String text) {
        record Code(String hash, long admin, String note) {}
        Code code=db.query("""
                SELECT return_hash,decided_by,decision_note FROM sim_cases
                WHERE payment_id=? AND attempts<5 AND return_until>NOW(6) AND return_hash IS NOT NULL
                """,(r,i) -> new Code(r.getString(1),r.getLong(2),r.getString(3)),c.id()).stream()
                .findFirst().orElseThrow(() -> ApiException.conflict("Cần mã trả hàng mới."));
        if (text==null || !Hashing.matches(code.hash(),Hashing.sha256Hex(text.strip().toUpperCase(Locale.ROOT)))) {
            db.update("UPDATE sim_cases SET attempts=attempts+1 WHERE payment_id=?",c.id());
            return new Result(null,true); // controller reports the error after this attempt commits
        }
        log(c,seller,"CONFIRM",null,null);
        finish(c,code.admin(),true,code.note());
        return new Result(null,false);
    }
}
