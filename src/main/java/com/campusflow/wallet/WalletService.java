package com.campusflow.wallet;

import com.campusflow.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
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

    public void demo(long user) {
        lock(user);
        if (db.update("UPDATE sim_wallets SET funded=1 WHERE user_id=? AND funded=0", user) != 1)
            throw ApiException.conflict("Bạn đã nhận số dư thử nghiệm.");
        record(user, user, null, "DEMO", DEMO, 0, "Số dư thử nghiệm một lần");
    }
}
