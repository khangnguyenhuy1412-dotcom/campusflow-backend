package com.campusflow.wallet;

import com.campusflow.common.exception.ApiException;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class WalletQueries {
    private final JdbcTemplate db;

    // SQL TIMESTAMPs are instants. Use epoch seconds to avoid applying the JVM zone
    // a second time when the MySQL session and the application run in different zones.
    public static Instant fromEpoch(java.math.BigDecimal seconds) {
        return seconds==null ? null : Instant.ofEpochSecond(seconds.longValue(),
                seconds.remainder(java.math.BigDecimal.ONE).movePointRight(9).longValue());
    }

    static void requireMember(JdbcTemplate db, long user) {
        if (db.queryForList("""
                SELECT id FROM users WHERE id=? AND is_active=1 AND is_verified=1
                AND NOT EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                    WHERE ur.user_id=? AND r.name='ROLE_ADMIN')
                """, Long.class,user,user).isEmpty())
            throw ApiException.forbidden("Cần tài khoản sinh viên đã xác minh.");
    }

    public static void requireAdmin(JdbcTemplate db, long actor) {
        if (db.queryForList("""
                SELECT u.id FROM users u JOIN user_roles ur ON u.id=ur.user_id JOIN roles r ON r.id=ur.role_id
                WHERE u.id=? AND u.is_active=1 AND r.name='ROLE_ADMIN'
                """, Long.class,actor).isEmpty())
            throw ApiException.forbidden("Chỉ quản trị viên được xử lý.");
    }

    public record Bank(long id, String bank, String number, String holder, boolean preferred) {}
    public record Balance(long userId, String name, long available, long held, boolean funded) {}
    public record Withdrawal(long id, long userId, String name, String destination, long amount, String status,
                             Long operatorId, String reference, String note, Instant created) {}
    public record Event(long id, long userId, long actorId, Long withdrawalId, String action, long availableDelta,
                        long heldDelta, long availableAfter, long heldAfter, String detail, Instant created) {}
    public record Member(long buying, long selling, long frozen, Balance balance, List<Bank> banks, List<Withdrawal> withdrawals, List<Event> events) {}
    public record Summary(long distributed, long escrowHeld, long funded, long paid, long available, long held, long pending, long discrepancies) {}
    public record Dashboard(Summary summary, List<Balance> wallets, List<Withdrawal> withdrawals, List<Event> events) {}

    private int offset(int page) {
        if (page < 0 || page > 1_000_000) throw ApiException.badRequest("Trang không hợp lệ.");
        return page * 20;
    }

    private List<Balance> balances(Long user, int page) {
        return db.query("""
                SELECT w.user_id,u.full_name,w.available,w.held,w.funded
                FROM sim_wallets w JOIN users u ON u.id=w.user_id WHERE (? IS NULL OR w.user_id=?)
                ORDER BY w.user_id DESC LIMIT 21 OFFSET ?
                """, (r,i) -> new Balance(r.getLong(1),r.getString(2),r.getLong(3),r.getLong(4),r.getBoolean(5)),
                user,user,offset(page));
    }

    private List<Withdrawal> orders(Long user, String state, int page) {
        return db.query("""
                SELECT w.id,w.user_id,u.full_name,w.destination,w.amount,w.status,w.operator_id,
                       w.reference_no,w.note,UNIX_TIMESTAMP(w.created_at)
                FROM sim_withdrawals w JOIN users u ON u.id=w.user_id
                WHERE (? IS NULL OR w.user_id=?) AND (? IS NULL OR w.status=?)
                ORDER BY w.id DESC LIMIT 21 OFFSET ?
                """, (r,i) -> new Withdrawal(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),
                        r.getLong(5),r.getString(6),r.getObject(7,Long.class),r.getString(8),r.getString(9),
                        fromEpoch(r.getBigDecimal(10))),user,user,state,state,offset(page));
    }

    private List<Event> events(Long user, int page) {
        return db.query("""
                SELECT *,UNIX_TIMESTAMP(created_at) AS event_epoch FROM sim_wallet_events WHERE (? IS NULL OR user_id=?) ORDER BY id DESC LIMIT 21 OFFSET ?
                """, (r,i) -> new Event(r.getLong("id"),r.getLong("user_id"),r.getLong("actor_id"),
                        r.getObject("withdrawal_id",Long.class),r.getString("action"),r.getLong("available_delta"),
                        r.getLong("held_delta"),r.getLong("available_after"),r.getLong("held_after"),
                        r.getString("detail"),fromEpoch(r.getBigDecimal("event_epoch"))),user,user,offset(page));
    }

    public Member member(long user, int page) {
        requireMember(db,user);
        var banks = db.query("""
                SELECT b.*,b.id=w.preferred_bank AS preferred FROM sim_banks b JOIN sim_wallets w ON w.user_id=b.user_id
                WHERE b.user_id=? ORDER BY preferred DESC,b.id DESC
                """, (r,i) -> new Bank(r.getLong("id"),r.getString("bank"),r.getString("account_no"),
                        r.getString("holder"),r.getBoolean("preferred")),user);
        var amounts = db.queryForObject("""
                SELECT SUM(IF(p.payer_id=? AND e.state IN ('HELD','DELIVERED'),p.amount,0)),
                    SUM(IF(p.payee_id=? AND e.state='WAITING',p.amount,0)),
                    SUM(IF(e.state IN ('FROZEN','REVIEW'),p.amount,0))
                FROM sim_escrows e JOIN payments p ON p.id=e.payment_id
                WHERE (p.payer_id=? OR p.payee_id=?) AND p.status='PAID'
                """,(r,i) -> new long[]{r.getLong(1),r.getLong(2),r.getLong(3)},user,user,user,user);
        return new Member(amounts[0],amounts[1],amounts[2],balances(user,0).stream().findFirst().orElse(new Balance(user,"",0,0,false)),
                banks,orders(user,null,page),events(user,page));
    }

    public Dashboard admin(long actor, Long user, String state, int page) {
        requireAdmin(db,actor);
        // Reconcile each wallet separately so opposite discrepancies never mask one another.
        Summary totals = db.queryForObject("""
                WITH e AS (SELECT user_id,SUM(available_delta) a,SUM(held_delta) h,
                    SUM(IF(action='DEMO',available_delta,0)) credit,
                    SUM(IF(payment_id IS NOT NULL,available_delta,0)) distributed FROM sim_wallet_events GROUP BY user_id),
                o AS (SELECT user_id,SUM(IF(status='COMPLETED',amount,0)) paid,
                    SUM(IF(status IN ('PENDING','PROCESSING','REVIEW_REQUIRED'),amount,0)) reserved,
                    SUM(status='PENDING') pending FROM sim_withdrawals GROUP BY user_id)
                SELECT SUM(e.distributed),
                    (SELECT SUM(p.amount) FROM sim_escrows h JOIN payments p ON p.id=h.payment_id WHERE p.status='PAID'),
                    SUM(e.credit),SUM(o.paid),SUM(w.available),SUM(w.held),SUM(o.pending),
                    SUM(w.available<>COALESCE(e.a,0) OR w.held<>COALESCE(e.h,0)
                        OR w.held<>COALESCE(o.reserved,0)
                        OR w.available+w.held+COALESCE(o.paid,0)<>COALESCE(e.credit,0)+COALESCE(e.distributed,0)
                        OR w.funded*500000<>COALESCE(e.credit,0))
                FROM sim_wallets w LEFT JOIN e ON e.user_id=w.user_id LEFT JOIN o ON o.user_id=w.user_id
                """, (r,i) -> new Summary(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5),r.getLong(6),r.getLong(7),r.getLong(8)));
        return new Dashboard(totals,balances(user,page),orders(user,state,page),events(user,page));
    }
}
