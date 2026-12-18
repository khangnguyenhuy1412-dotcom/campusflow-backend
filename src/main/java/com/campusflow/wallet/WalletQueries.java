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

    static void requireMember(JdbcTemplate db, long user) {
        if (db.queryForList("""
                SELECT id FROM users WHERE id=? AND is_active=1 AND is_verified=1
                AND NOT EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                    WHERE ur.user_id=? AND r.name='ROLE_ADMIN')
                """, Long.class,user,user).isEmpty())
            throw ApiException.forbidden("Cần tài khoản sinh viên đã xác minh.");
    }

    public record Balance(long userId, String name, long available, long held, boolean funded) {}
    public record Event(long id, long userId, long actorId, Long withdrawalId, String action, long availableDelta,
                        long heldDelta, long availableAfter, long heldAfter, String detail, Instant created) {}
    public record Member(Balance balance, List<Event> events) {}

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

    private List<Event> events(Long user, int page) {
        return db.query("""
                SELECT * FROM sim_wallet_events WHERE (? IS NULL OR user_id=?) ORDER BY id DESC LIMIT 21 OFFSET ?
                """, (r,i) -> new Event(r.getLong("id"),r.getLong("user_id"),r.getLong("actor_id"),
                        r.getObject("withdrawal_id",Long.class),r.getString("action"),r.getLong("available_delta"),
                        r.getLong("held_delta"),r.getLong("available_after"),r.getLong("held_after"),
                        r.getString("detail"),r.getTimestamp("created_at").toInstant()),user,user,offset(page));
    }

    public Member member(long user, int page) {
        requireMember(db,user);
        return new Member(balances(user,0).stream().findFirst().orElse(new Balance(user,"",0,0,false)),
                events(user,page));
    }
}
