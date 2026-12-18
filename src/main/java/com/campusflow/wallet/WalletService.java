package com.campusflow.wallet;

import com.campusflow.common.exception.ApiException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class WalletService {
    private final JdbcTemplate db;
    private static final long DEMO = 500_000;
    private static final Set<String> BANKS = Set.of("Campus Bank", "Uni Bank", "Green Bank");

    public record BankInput(String bank, String number, String holder) {}
    public record Request(long bankId, long amount, UUID key) {}
    public record Decision(String status, String note, String reference) {}

    private void lock(long user) {
        WalletQueries.requireMember(db, user);
        db.update("INSERT INTO sim_wallets(user_id) VALUES (?) ON DUPLICATE KEY UPDATE user_id=user_id", user);
        db.queryForObject("SELECT user_id FROM sim_wallets WHERE user_id=? FOR UPDATE", Long.class, user);
    }

    // Caller holds the wallet lock. Balance, immutable history and withdrawal change commit together.
    private void record(long user, long actor, Long id, String action, long available, long held, String detail) {
        if (available != 0 || held != 0) {
            if (db.update("""
                    UPDATE sim_wallets SET available=available+?, held=held+?
                    WHERE user_id=? AND available+?>=0 AND held+?>=0
                    """, available, held, user, available, held) != 1)
                throw ApiException.conflict("Số dư không đủ hoặc đã thay đổi.");
        }
        db.update("""
                INSERT INTO sim_wallet_events(user_id,actor_id,withdrawal_id,action,available_delta,
                    held_delta,available_after,held_after,detail)
                SELECT user_id,?,?,?,?,?,available,held,? FROM sim_wallets WHERE user_id=?
                """, actor, id, action, available, held, detail, user);
    }

    // The caller locks the payment. The unique payment_id also prevents a second distribution.
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void creditEscrow(com.campusflow.payment.entity.Payment payment, boolean refund, boolean adjudicated) {
        long user = (refund ? payment.getPayer() : payment.getPayee()).getId();
        long amount = payment.getAmount().longValueExact();
        db.update("INSERT INTO sim_wallets(user_id) VALUES (?) ON DUPLICATE KEY UPDATE user_id=user_id",user);
        if (db.update("UPDATE sim_wallets SET available=available+? WHERE user_id=? AND available+held+?<=9007199254740991",
                amount,user,amount) != 1) throw ApiException.conflict("Vượt giới hạn số dư mô phỏng.");
        db.update("""
                INSERT INTO sim_wallet_events(user_id,actor_id,payment_id,action,available_delta,
                    held_delta,available_after,held_after,detail)
                SELECT user_id,0,?,?,?,0,available,held,? FROM sim_wallets WHERE user_id=?
                """, payment.getId(),(adjudicated ? "CASE_" : "ESCROW_") + (refund ? "REFUND" : "SALE"),amount,payment.getTxnRef(),user);
    }

    public void demo(long user) {
        lock(user);
        if (db.update("UPDATE sim_wallets SET funded=1 WHERE user_id=? AND funded=0", user) != 1)
            throw ApiException.conflict("Bạn đã nhận số dư thử nghiệm.");
        record(user, user, null, "DEMO", DEMO, 0, "Số dư thử nghiệm một lần");
    }

    private static String text(String raw, int limit) {
        String value = raw == null ? "" : raw.strip();
        if (value.isBlank() || value.length() > limit || value.chars().anyMatch(Character::isISOControl))
            throw ApiException.badRequest("Kiểm tra nội dung và độ dài trường nhập.");
        return value;
    }

    private void ownedBank(long user, long id) {
        if (db.queryForList("SELECT id FROM sim_banks WHERE user_id=? AND id=?", Long.class, user, id).isEmpty())
            throw ApiException.notFound("Không tìm thấy tài khoản thử nghiệm.");
    }

    public void saveBank(long user, Long old, BankInput input) {
        lock(user);
        String bank = text(input.bank(), 40);
        String number = text(input.number(), 10);
        String holder = text(input.holder(), 80);
        if (!BANKS.contains(bank) || !number.matches("[0-9]{4,8}"))
            throw ApiException.badRequest("Chọn ngân hàng mẫu và nhập 4–8 chữ số giả lập.");
        // Replace instead of mutating the destination of a stale withdrawal form.
        if (old != null) {
            ownedBank(user, old);
            db.update("DELETE FROM sim_banks WHERE id=?", old);
        }
        try {
            db.update("INSERT INTO sim_banks(user_id,bank,account_no,holder) VALUES (?,?,?,?)",
                    user, bank, "SIM-" + number, holder);
        } catch (DuplicateKeyException ex) {
            throw ApiException.conflict("Tài khoản này đã được thêm.");
        }
        Long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        db.update("""
                UPDATE sim_wallets SET preferred_bank=? WHERE user_id=?
                AND (preferred_bank IS NULL OR preferred_bank=?)
                """, id, user, old);
        record(user, user, null, old == null ? "ADD_BANK" : "EDIT_BANK", 0, 0, bank + " · SIM-" + number);
    }

    public void changeBank(long user, long id, boolean remove) {
        lock(user);
        ownedBank(user, id);
        if (remove) {
            db.update("DELETE FROM sim_banks WHERE id=?", id);
            db.update("""
                    UPDATE sim_wallets SET preferred_bank=(SELECT MIN(id) FROM sim_banks WHERE user_id=?)
                    WHERE user_id=? AND preferred_bank=?
                    """, user, user, id);
        } else {
            db.update("UPDATE sim_wallets SET preferred_bank=? WHERE user_id=?", id, user);
        }
        record(user, user, null, remove ? "DELETE_BANK" : "DEFAULT_BANK", 0, 0, "Tài khoản #" + id);
    }

    public void request(long user, Request input) {
        long amount = input.amount();
        if (amount <= 0 || amount > 9_007_199_254_740_991L || input.key() == null)
            throw ApiException.badRequest("Số tiền hoặc mã yêu cầu không hợp lệ.");
        lock(user);
        var previous = db.query("""
                SELECT amount,bank_id FROM sim_withdrawals WHERE user_id=? AND request_key=?
                """, (rs,i) -> rs.getLong(1) == amount && rs.getLong(2) == input.bankId(), user, input.key().toString());
        if (!previous.isEmpty()) {
            if (!previous.getFirst()) throw ApiException.conflict("Mã yêu cầu đã dùng cho nội dung khác.");
            return;
        }
        if (db.update("""
                INSERT INTO sim_withdrawals(user_id,request_key,amount,bank_id,destination)
                SELECT user_id,?,?,id,CONCAT(bank,' · ',account_no,' · ',holder)
                FROM sim_banks WHERE user_id=? AND id=?
                """, input.key().toString(), amount, user, input.bankId()) != 1)
            throw ApiException.notFound("Tài khoản đã thay đổi. Hãy chọn lại.");
        Long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        record(user, user, id, "PENDING", -amount, amount, "Giữ tiền chờ rút");
    }

    private record Order(long user, long amount, String status, long operator) {}

    public void cancel(long user, long id) {
        lock(user);
        transition(user, id, new Decision("CANCELLED", "Chủ ví đã hủy", null), false);
    }

    public void decide(long actor, long id, Decision decision) {
        WalletQueries.requireAdmin(db, actor);
        // Acquire locks in the same order as a user cancellation.
        if (db.queryForList("""
                SELECT user_id FROM sim_wallets WHERE user_id=(SELECT user_id FROM sim_withdrawals WHERE id=?)
                FOR UPDATE
                """, Long.class, id).isEmpty()) throw ApiException.notFound("Không tìm thấy lệnh rút.");
        transition(actor, id, decision, true);
    }

    private void transition(long actor, long id, Decision decision, boolean admin) {
        Order order = db.query("""
                SELECT user_id,amount,status,operator_id FROM sim_withdrawals WHERE id=? FOR UPDATE
                """, (rs,i) -> new Order(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getLong(4)), id)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh rút."));
        if (!admin && actor != order.user()) throw ApiException.notFound("Không tìm thấy lệnh rút.");
        if (admin && actor == order.user()) throw ApiException.forbidden("Không tự duyệt lệnh rút.");
        String next = text(decision.status(), 24);
        boolean pending = order.status().equals("PENDING");
        boolean processing = order.status().equals("PROCESSING");
        boolean review = order.status().equals("REVIEW_REQUIRED");
        boolean allowed = !admin ? pending && next.equals("CANCELLED") :
                pending ? Set.of("REJECTED","PROCESSING").contains(next) :
                actor == order.operator() && ((processing && next.equals("REVIEW_REQUIRED"))
                || ((processing || review) && Set.of("COMPLETED","FAILED").contains(next)));
        if (!allowed) throw ApiException.conflict("Trạng thái hoặc người xử lý đã thay đổi.");
        long amount = order.amount();
        String ref = null;
        String note = switch (next) {
            case "PROCESSING" -> "Admin đã tiếp nhận";
            case "COMPLETED" -> "Đã chi mô phỏng";
            default -> text(decision.note(), 220);
        };
        if (next.equals("COMPLETED")) {
            ref = text(decision.reference(), 40).toUpperCase(Locale.ROOT);
            if (!ref.matches("SIM-[A-Z0-9-]{4,32}")) throw ApiException.badRequest("Mã chi mẫu phải bắt đầu với SIM-.");
        }
        try {
            db.update("UPDATE sim_withdrawals SET status=?,operator_id=?,reference_no=?,note=? WHERE id=?",
                    next, admin ? actor : null, ref, note, id);
        } catch (DuplicateKeyException ex) {
            throw ApiException.conflict("Mã chi đã được ghi nhận ở một lệnh khác.");
        }
        boolean release = Set.of("REJECTED","CANCELLED","FAILED").contains(next);
        record(order.user(), actor, id, next, release ? amount : 0,
                release || ref != null ? -amount : 0, ref == null ? note : ref);
    }
}
