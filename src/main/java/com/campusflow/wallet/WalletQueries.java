package com.campusflow.wallet;

import com.campusflow.payment.dto.PayoutAccountResponse;
import com.campusflow.payment.entity.PayoutAccount;
import com.campusflow.payment.repository.PayoutAccountRepository;
import com.campusflow.moderation.entity.ReportStatus;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of the wallet: the owner's page and the admin's withdrawal queue. */
@Service
public class WalletQueries {

    static final int PAGE = 20;
    static final Duration NEW_ACCOUNT = Duration.ofDays(14);
    static final Duration RECENT_BANK_CHANGE = Duration.ofDays(7);
    static final long LARGE_AMOUNT = 5_000_000;
    private static final Set<String> STATES = Set.of("PENDING", "PROCESSING", "REVIEW_REQUIRED", "COMPLETED", "REJECTED",
            "CANCELLED", "FAILED");

    public record Balance(long available, long held) {
    }

    public record Withdrawal(long id, long userId, String name, String email, long amount, String destination,
            String status, Long operatorId, String reference, String note, Instant createdAt, Instant updatedAt,
            List<String> riskFlags, String blockedReason) {
    }

    public record Entry(long id, String action, long availableDelta, long heldDelta, long availableAfter, long heldAfter,
            String detail, Long paymentId, Long withdrawalId, Instant createdAt) {
    }

    /** {@code incoming}: sale money still held for deals in progress; it reaches the wallet when they end well. */
    public record MemberView(Balance balance, long incoming, PayoutAccountResponse payoutAccount, String withdrawBlockedReason,
            long minWithdrawal, long maxWithdrawal, List<Withdrawal> withdrawals, List<Entry> entries) {
    }

    /** {@code escrowHeld}: buyers' money the platform still holds for deals (paid, or waiting for the wallet). */
    public record Summary(long walletsAvailable, long walletsHeld, long escrowHeld, long pending, long processing,
            long paidOut) {
    }

    public record AdminView(Summary summary, List<Withdrawal> withdrawals) {
    }

    private final JdbcTemplate db;
    private final PayoutAccountRepository accounts;
    private final UserRepository users;
    private final ReportRepository reports;
    private final WalletService wallet;
    private final Duration coolingOff;

    public WalletQueries(JdbcTemplate db, PayoutAccountRepository accounts, UserRepository users, ReportRepository reports,
            WalletService wallet, @Value("${app.payment.payout-account-cooling-off:0s}") Duration coolingOff) {
        this.db = db;
        this.accounts = accounts;
        this.users = users;
        this.reports = reports;
        this.wallet = wallet;
        this.coolingOff = coolingOff;
    }

    @Transactional(readOnly = true)
    public MemberView member(long userId, int page) {
        Balance balance = balance(userId);
        Long incoming = db.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM payments
                WHERE payee_id = ? AND status IN ('PAID', 'RELEASE_PENDING')
                """, Long.class, userId);
        Optional<PayoutAccount> account = accounts.findById(userId);
        String blocked = account.isEmpty()
                ? "Hãy thêm tài khoản nhận tiền trước khi rút."
                : users.findById(userId).map(user -> wallet.accountProblem(user, account.get(), Instant.now())).orElse(null);
        int offset = Math.max(page, 0) * PAGE;
        List<Withdrawal> withdrawals = db.query("""
                SELECT w.*, u.full_name, u.email FROM wallet_withdrawals w JOIN users u ON u.id = w.user_id
                WHERE w.user_id = ? ORDER BY w.id DESC LIMIT ? OFFSET ?
                """, (rs, i) -> withdrawal(rs, List.of(), null), userId, PAGE, offset);
        List<Entry> entries = db.query("""
                SELECT * FROM wallet_entries WHERE user_id = ? ORDER BY id DESC LIMIT ? OFFSET ?
                """, (rs, i) -> entry(rs), userId, PAGE, offset);
        return new MemberView(balance, incoming == null ? 0 : incoming,
                account.map(found -> PayoutAccountResponse.from(found, coolingOff)).orElse(null), blocked,
                WalletService.MIN_WITHDRAWAL, WalletService.MAX_WITHDRAWAL, withdrawals, entries);
    }

    /** Waiting withdrawals first (oldest first), then the rest newest first; {@code state} filters. */
    @Transactional(readOnly = true)
    public AdminView admin(int page, String state) {
        String filter = state != null && STATES.contains(state) ? state : null;
        Summary summary = db.queryForObject("""
                SELECT (SELECT COALESCE(SUM(available), 0) FROM wallets),
                       (SELECT COALESCE(SUM(held), 0) FROM wallets),
                       (SELECT COALESCE(SUM(amount), 0) FROM payments
                        WHERE status IN ('PAID', 'RELEASE_PENDING', 'REFUND_PENDING') AND provider <> 'MOCK'),
                       (SELECT COUNT(*) FROM wallet_withdrawals WHERE status = 'PENDING'),
                       (SELECT COUNT(*) FROM wallet_withdrawals WHERE status IN ('PROCESSING', 'REVIEW_REQUIRED')),
                       (SELECT COALESCE(SUM(amount), 0) FROM wallet_withdrawals WHERE status = 'COMPLETED')
                """, (rs, i) -> new Summary(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                rs.getLong(6)));
        Instant now = Instant.now();
        List<Withdrawal> rows = db.query("""
                SELECT w.*, u.full_name, u.email FROM wallet_withdrawals w JOIN users u ON u.id = w.user_id
                WHERE (? IS NULL OR w.status = ?)
                ORDER BY CASE WHEN w.status IN ('PENDING', 'PROCESSING', 'REVIEW_REQUIRED') THEN 0 ELSE 1 END,
                         CASE WHEN w.status IN ('PENDING', 'PROCESSING', 'REVIEW_REQUIRED') THEN w.id ELSE -w.id END
                LIMIT ? OFFSET ?
                """, (rs, i) -> withdrawal(rs, null, null), filter, filter, PAGE, Math.max(page, 0) * PAGE);
        List<Withdrawal> withFlags = new ArrayList<>();
        for (Withdrawal row : rows) {
            boolean open = Set.of("PENDING", "PROCESSING", "REVIEW_REQUIRED").contains(row.status());
            withFlags.add(open ? withRisk(row, now) : row);
        }
        return new AdminView(summary, withFlags);
    }

    /** Simple warning signs and whether the transfer may go ahead; the admin decides what they mean. */
    private Withdrawal withRisk(Withdrawal row, Instant now) {
        User user = users.findById(row.userId()).orElse(null);
        Optional<PayoutAccount> account = accounts.findById(row.userId());
        List<String> flags = new ArrayList<>();
        if (user != null && user.getCreatedAt() != null && user.getCreatedAt().isAfter(now.minus(NEW_ACCOUNT))) {
            flags.add("NEW_ACCOUNT");
        }
        if (account.isPresent() && account.get().getUpdatedAt().isAfter(now.minus(RECENT_BANK_CHANGE))) {
            flags.add("BANK_ACCOUNT_CHANGED_RECENTLY");
        }
        if (account.isPresent() && !row.destination().equals(account.get().describe())) {
            flags.add("BANK_ACCOUNT_CHANGED_SINCE_REQUEST");
        }
        if (reports.countByTargetUser_IdAndAutomaticFalseAndStatus(row.userId(), ReportStatus.OPEN) > 0) {
            flags.add("OPEN_REPORTS");
        }
        if (row.amount() >= LARGE_AMOUNT) {
            flags.add("LARGE_AMOUNT");
        }
        String blocked = user == null ? "Người dùng không còn tồn tại."
                : !user.isActive() ? "Tài khoản đang bị khóa."
                : account.isEmpty() ? "Người dùng đã xóa tài khoản nhận tiền."
                : wallet.accountProblem(user, account.get(), now);
        return new Withdrawal(row.id(), row.userId(), row.name(), row.email(), row.amount(), row.destination(), row.status(),
                row.operatorId(), row.reference(), row.note(), row.createdAt(), row.updatedAt(), flags, blocked);
    }

    private Balance balance(long userId) {
        return db.query("SELECT available, held FROM wallets WHERE user_id = ?",
                        (rs, i) -> new Balance(rs.getLong(1), rs.getLong(2)), userId)
                .stream().findFirst().orElse(new Balance(0, 0));
    }

    private static Withdrawal withdrawal(ResultSet rs, List<String> flags, String blocked) throws SQLException {
        return new Withdrawal(rs.getLong("id"), rs.getLong("user_id"), rs.getString("full_name"), rs.getString("email"),
                rs.getLong("amount"), rs.getString("destination"), rs.getString("status"),
                rs.getObject("operator_id", Long.class), rs.getString("reference_no"), rs.getString("note"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                flags == null ? List.of() : flags, blocked);
    }

    private static Entry entry(ResultSet rs) throws SQLException {
        return new Entry(rs.getLong("id"), rs.getString("action"), rs.getLong("available_delta"), rs.getLong("held_delta"),
                rs.getLong("available_after"), rs.getLong("held_after"), rs.getString("detail"),
                rs.getObject("payment_id", Long.class), rs.getObject("withdrawal_id", Long.class),
                rs.getTimestamp("created_at").toInstant());
    }
}
