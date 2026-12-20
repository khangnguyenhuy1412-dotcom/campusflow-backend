package com.campusflow.wallet;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.notification.entity.NotificationType;
import com.campusflow.notification.service.NotificationDraft;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.payment.entity.PayoutAccount;
import com.campusflow.payment.repository.PayoutAccountRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The CampusFlow wallet. Money a buyer paid through payOS is still held for the deal; once the deal
 * is settled it is credited here (sale proceeds to the seller, refunds to the buyer), and it only
 * leaves the platform through a withdrawal that an admin transfers by hand.
 * <p>
 * Every balance change writes one row to the append-only {@code wallet_entries} ledger with the
 * balance after it, inside the same transaction and while the wallet row is locked, so the ledger
 * always adds up to the balance. A withdrawal moves money from {@code available} to {@code held}
 * until it is paid (held goes down) or rejected, cancelled or failed (back to available).
 */
@Slf4j
@Service
public class WalletService {

    /** Bank transfers below this are not worth an admin's time. */
    static final long MIN_WITHDRAWAL = 10_000;
    static final long MAX_WITHDRAWAL = 50_000_000;
    /** What a real bank reference looks like: letters, digits and dashes. */
    private static final String REFERENCE = "[A-Za-z0-9-]{4,40}";

    public record WithdrawRequest(Long amount, UUID key) {
    }

    public record Decision(String status, String note, String reference) {
    }

    private record Order(long user, long amount, String status, Long operator) {
    }

    private final JdbcTemplate db;
    private final PayoutAccountRepository accounts;
    private final UserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;
    private final Duration coolingOff;

    public WalletService(JdbcTemplate db, PayoutAccountRepository accounts, UserRepository users,
            NotificationService notifications, AuditService audit,
            @Value("${app.payment.payout-account-cooling-off:0s}") Duration coolingOff) {
        this.db = db;
        this.accounts = accounts;
        this.users = users;
        this.notifications = notifications;
        this.audit = audit;
        this.coolingOff = coolingOff;
    }

    // ------------------------------------------------------------------ money in

    /**
     * Credits a settled payment to a wallet. The caller holds the payment row lock; the unique
     * (payment_id, action) key also makes a second credit of the same payment impossible.
     *
     * @return false when this payment was already credited for this action
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean credit(long userId, long paymentId, String action, long amount, String detail) {
        if (amount <= 0) {
            return false;
        }
        lock(userId);
        Integer done = db.queryForObject("SELECT COUNT(*) FROM wallet_entries WHERE payment_id=? AND action=?",
                Integer.class, paymentId, action);
        if (done != null && done > 0) {
            return false;
        }
        record(userId, null, paymentId, null, action, amount, 0, detail);
        return true;
    }

    // ------------------------------------------------------------------ withdrawals by the owner

    /** Reserves the amount and queues a transfer to the user's payout account. Retrying the same key is harmless. */
    @Transactional
    public long requestWithdrawal(long userId, WithdrawRequest request) {
        if (request.amount() == null || request.key() == null) {
            throw ApiException.badRequest("Nhập số tiền cần rút.");
        }
        long amount = request.amount();
        if (amount < MIN_WITHDRAWAL || amount > MAX_WITHDRAWAL) {
            throw ApiException.badRequest("Mỗi lần rút từ " + vnd(MIN_WITHDRAWAL) + " đến " + vnd(MAX_WITHDRAWAL) + ".");
        }
        lock(userId);
        var previous = db.query("SELECT id, amount FROM wallet_withdrawals WHERE user_id=? AND request_key=?",
                (rs, i) -> new long[] {rs.getLong(1), rs.getLong(2)}, userId, request.key().toString());
        if (!previous.isEmpty()) {
            if (previous.getFirst()[1] != amount) {
                throw ApiException.conflict("Mã yêu cầu đã được dùng cho một lệnh rút khác.");
            }
            return previous.getFirst()[0]; // the same click sent twice
        }
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        PayoutAccount account = accounts.findById(userId)
                .orElseThrow(() -> ApiException.badRequest("Hãy thêm tài khoản nhận tiền trước khi rút."));
        String problem = accountProblem(user, account, Instant.now());
        if (problem != null) {
            throw ApiException.conflict(problem);
        }
        db.update("INSERT INTO wallet_withdrawals(user_id, request_key, amount, destination) VALUES (?,?,?,?)",
                userId, request.key().toString(), amount, account.describe());
        Long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        record(userId, userId, null, id, "WITHDRAW_REQUESTED", -amount, amount, "Giữ tiền chờ chuyển khoản");
        log.info("User {} asked to withdraw {} (withdrawal {})", userId, amount, id);
        return id;
    }

    /** The owner takes back a withdrawal nobody has started on yet. */
    @Transactional
    public void cancel(long userId, long withdrawalId) {
        lock(userId);
        transition(userId, withdrawalId, new Decision("CANCELLED", "Chủ ví đã hủy", null), false);
    }

    // ------------------------------------------------------------------ withdrawals by an admin

    /**
     * PENDING: take it up (PROCESSING) or reject it. PROCESSING, by the admin who took it up: paid
     * (COMPLETED, with the bank reference), failed, or needs a check (REVIEW_REQUIRED). Nobody decides
     * their own withdrawal.
     */
    @Transactional
    public void decide(long adminId, long withdrawalId, Decision decision) {
        Long owner = db.query("SELECT user_id FROM wallet_withdrawals WHERE id=?", (rs, i) -> rs.getLong(1), withdrawalId)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh rút."));
        lock(owner); // same lock order as a cancellation by the owner
        transition(adminId, withdrawalId, decision, true);
    }

    private void transition(long actor, long id, Decision decision, boolean admin) {
        Order order = db.query("SELECT user_id, amount, status, operator_id FROM wallet_withdrawals WHERE id=? FOR UPDATE",
                        (rs, i) -> new Order(rs.getLong(1), rs.getLong(2), rs.getString(3), (Long) rs.getObject(4, Long.class)),
                        id)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh rút."));
        if (!admin && actor != order.user()) {
            throw ApiException.notFound("Không tìm thấy lệnh rút.");
        }
        if (admin && actor == order.user()) {
            throw ApiException.forbidden("Bạn không thể tự duyệt lệnh rút của chính mình.");
        }
        String next = decision.status() == null ? "" : decision.status().strip().toUpperCase(Locale.ROOT);
        boolean takenBySelf = order.operator() != null && order.operator() == actor;
        boolean allowed = switch (order.status()) {
            case "PENDING" -> admin ? Set.of("PROCESSING", "REJECTED").contains(next) : next.equals("CANCELLED");
            case "PROCESSING" -> admin && takenBySelf && Set.of("COMPLETED", "FAILED", "REVIEW_REQUIRED").contains(next);
            case "REVIEW_REQUIRED" -> admin && takenBySelf && Set.of("COMPLETED", "FAILED").contains(next);
            default -> false;
        };
        if (!allowed) {
            throw ApiException.conflict("Lệnh rút đã đổi trạng thái hoặc đang do admin khác xử lý.");
        }
        String reference = null;
        String note = switch (next) {
            case "PROCESSING" -> "Admin đã tiếp nhận";
            case "COMPLETED" -> "Đã chuyển khoản";
            case "CANCELLED" -> "Chủ ví đã hủy";
            default -> text(decision.note(), 220, "Ghi rõ lý do.");
        };
        if (next.equals("COMPLETED")) {
            reference = text(decision.reference(), 40, "Nhập mã giao dịch ngân hàng.").toUpperCase(Locale.ROOT);
            if (!reference.matches(REFERENCE)) {
                throw ApiException.badRequest("Mã giao dịch chỉ gồm chữ, số và dấu gạch ngang (4-40 ký tự).");
            }
        }
        try {
            db.update("UPDATE wallet_withdrawals SET status=?, operator_id=COALESCE(operator_id, ?), reference_no=?, note=? WHERE id=?",
                    next, admin ? actor : null, reference, note, id);
        } catch (DuplicateKeyException ex) {
            throw ApiException.conflict("Mã giao dịch này đã được ghi cho một lệnh rút khác.");
        }
        long amount = order.amount();
        boolean giveBack = Set.of("REJECTED", "CANCELLED", "FAILED").contains(next);
        boolean paid = next.equals("COMPLETED");
        record(order.user(), actor, null, id, "WITHDRAW_" + next, giveBack ? amount : 0, giveBack || paid ? -amount : 0,
                paid ? "Mã giao dịch " + reference : note);
        if (admin) {
            audit.record(actor, AuditAction.WITHDRAWAL_DECIDED, "WITHDRAWAL", id,
                    next + ": " + amount + " VND" + (reference == null ? "" : " (ref " + reference + ")")
                            + (giveBack ? " - " + note : ""));
            tellOwner(order, next, reference, note);
        }
        log.info("Withdrawal {} {} by {}", id, next, actor);
    }

    private void tellOwner(Order order, String status, String reference, String note) {
        String amount = vnd(order.amount());
        NotificationDraft draft = switch (status) {
            case "COMPLETED" -> draft(order.user(), "Đã chuyển " + amount + " về tài khoản của bạn",
                    "Ban quản trị đã chuyển khoản lệnh rút " + amount + " (mã giao dịch " + reference + ").");
            case "REJECTED" -> draft(order.user(), "Lệnh rút " + amount + " bị từ chối",
                    "Tiền đã được trả lại vào ví. Lý do: " + note);
            case "FAILED" -> draft(order.user(), "Chuyển khoản lệnh rút " + amount + " không thành công",
                    "Tiền đã được trả lại vào ví. Kiểm tra tài khoản nhận tiền rồi rút lại. Lý do: " + note);
            default -> null;
        };
        if (draft != null) {
            notifications.create(draft);
        }
    }

    private NotificationDraft draft(long userId, String title, String message) {
        return new NotificationDraft(users.getReferenceById(userId), NotificationType.WITHDRAWAL_UPDATED, title, message,
                null, null, null);
    }

    // ------------------------------------------------------------------ helpers

    /** Why money cannot be sent to this account now, or null. Shown to the user and to the admin. */
    String accountProblem(User user, PayoutAccount account, Instant now) {
        if (!account.getAccountHolder().equals(PayoutAccount.holderFor(user.getFullName()))) {
            return "Tên chủ tài khoản không còn khớp với họ tên của bạn. Hãy lưu lại tài khoản nhận tiền.";
        }
        if (!coolingOff.isZero() && account.getUpdatedAt().plus(coolingOff).isAfter(now)) {
            return "Tài khoản nhận tiền vừa được thay đổi. Vì an toàn, bạn có thể rút sau khi hết thời gian chờ.";
        }
        return null;
    }

    private void lock(long userId) {
        db.update("INSERT INTO wallets(user_id) VALUES (?) ON DUPLICATE KEY UPDATE user_id=user_id", userId);
        db.queryForObject("SELECT user_id FROM wallets WHERE user_id=? FOR UPDATE", Long.class, userId);
    }

    /** The caller holds the wallet lock: the balance and its ledger line change together. */
    private void record(long userId, Long actorId, Long paymentId, Long withdrawalId, String action,
            long availableDelta, long heldDelta, String detail) {
        if (availableDelta != 0 || heldDelta != 0) {
            int changed = db.update("""
                    UPDATE wallets SET available = available + ?, held = held + ?
                    WHERE user_id = ? AND available + ? >= 0 AND held + ? >= 0
                    """, availableDelta, heldDelta, userId, availableDelta, heldDelta);
            if (changed != 1) {
                throw ApiException.conflict("Số dư khả dụng không đủ.");
            }
        }
        db.update("""
                INSERT INTO wallet_entries(user_id, actor_id, payment_id, withdrawal_id, action, available_delta,
                    held_delta, available_after, held_after, detail)
                SELECT user_id, ?, ?, ?, ?, ?, ?, available, held, ? FROM wallets WHERE user_id = ?
                """, actorId, paymentId, withdrawalId, action, availableDelta, heldDelta,
                detail.length() > 255 ? detail.substring(0, 255) : detail, userId);
    }

    private static String text(String raw, int limit, String message) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty() || value.length() > limit || value.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest(message);
        }
        return value;
    }

    static String vnd(long amount) {
        return NumberFormat.getInstance(Locale.forLanguageTag("vi-VN")).format(amount) + " ₫";
    }
}
