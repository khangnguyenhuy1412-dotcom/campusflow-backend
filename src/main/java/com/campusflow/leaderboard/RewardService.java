package com.campusflow.leaderboard;

import com.campusflow.common.exception.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class RewardService {
    private final JdbcTemplate db;

    public record Product(String code, String name, String kind, int cost, int days, boolean enabled, int minPartners) {}
    public record Grant(long id, long userId, String owner, String code, String name, String kind, String origin,
                        String state, boolean equipped, Instant expires, int cost, String reason, boolean revocable) {}
    public record Wallet(long earned, long pending, long spent, List<Product> catalog, List<Grant> grants) {}
    public record Promotion(long id, String title, String code) {}

    List<Product> catalog() {
        return db.query("SELECT * FROM reward_catalog ORDER BY cost,code", (rs,i) ->
                new Product(rs.getString("code"), rs.getString("name"), rs.getString("kind"),
                        rs.getInt("cost"), rs.getInt("days_valid"), rs.getBoolean("enabled"),rs.getInt("min_partners")));
    }

    public void configure(String code, int cost, int days, boolean enabled, int minPartners) {
        if ((cost==0 && List.of("PASS","BUMP","FEATURE","OCEAN","DAWN").contains(code)) || cost < 0 || cost > 100000 || days < 1 || days > 365 || minPartners < 1 || minPartners > 100)
            throw ApiException.badRequest("Giá hoặc thời hạn không hợp lệ.");
        db.queryForObject("SELECT id FROM leaderboard_sync WHERE id=1 FOR UPDATE", Integer.class);
        if (db.update("UPDATE reward_catalog SET cost=?,days_valid=?,enabled=?,min_partners=? WHERE code=? AND (cost>0 OR ?=0)",
                cost, days, enabled, minPartners,code,cost) != 1) throw ApiException.notFound("Không tìm thấy vật phẩm.");
    }

    private static final String GRANTS = """
            SELECT g.*, u.full_name, c.name, c.kind,
                (SELECT reason FROM reward_events e WHERE e.grant_id=g.id AND action='REVOKE' LIMIT 1) AS reason,
                CASE WHEN g.state IN ('READY','OWNED') AND g.expires_at<=CURRENT_TIMESTAMP
                     THEN 'EXPIRED' ELSE g.state END AS visible_state,
                (g.week_start IS NOT NULL AND ((g.state IN ('READY','OWNED') AND g.expires_at>CURRENT_TIMESTAMP)
                  OR (g.state='USED' AND g.promoted_until>CURRENT_TIMESTAMP))) AS revocable
            FROM reward_grants g JOIN reward_catalog c ON c.code=g.code JOIN users u ON u.id=g.user_id
            """;

    private Grant grant(ResultSet rs, int index) throws SQLException {
        String state = rs.getString("visible_state");
        return new Grant(rs.getLong("id"), rs.getLong("user_id"), rs.getString("full_name"),
                rs.getString("code"), rs.getString("name"), rs.getString("kind"), rs.getString("origin"),
                state, state.equals("OWNED") && rs.getBoolean("equipped"), rs.getTimestamp("expires_at").toInstant(),
                rs.getInt("cost"), rs.getString("reason"),rs.getBoolean("revocable"));
    }

    public List<Grant> history(int page) {
        if (page < 0 || page > 100000) throw ApiException.badRequest("Trang không hợp lệ.");
        return db.query(GRANTS + " WHERE g.id>0 ORDER BY g.id DESC LIMIT 50 OFFSET ?", this::grant, page*50);
    }

    public List<String> profile(long user) {
        return db.queryForList("""
                SELECT g.code FROM reward_grants g JOIN users u ON u.id=g.user_id
                WHERE g.user_id=? AND u.is_active=1 AND g.equipped=1
                AND g.state='OWNED' AND g.expires_at>CURRENT_TIMESTAMP
                """, String.class, user);
    }

    public List<Promotion> showcase(Long viewer) {
        return db.query("""
                SELECT i.id,i.title,g.code FROM reward_grants g JOIN items i ON g.item_id=i.id
                JOIN users u ON i.user_id=u.id WHERE g.state='USED' AND g.promoted_until>CURRENT_TIMESTAMP
                AND i.status='AVAILABLE' AND i.user_id=g.user_id AND u.is_active=1
                AND NOT EXISTS (SELECT 1 FROM user_blocks b WHERE (b.blocker_id=? AND b.blocked_id=u.id)
                       OR (b.blocked_id=? AND b.blocker_id=u.id))
                ORDER BY g.promoted_until DESC,g.id DESC
                """, (r,i) -> new Promotion(r.getLong(1),r.getString(2),r.getString(3)), viewer,viewer);
    }

    /**
     * Campus Points come from current verified rows, never from ranks or the reputation score. A deal is
     * worth 5; a giveaway adds only a little (+2, +3 more for a textbook) because a gift costs nothing to
     * fake, while a deal paid through CampusFlow adds 15 because real money moved. At most two deals
     * with the same person count per week, so two friends trading back and forth cannot farm points.
     */
    static final String CREDITS = """
            SELECT COALESCE(SUM(IF(mature,cp,0)),0),COALESCE(SUM(IF(mature,0,cp)),0) FROM (
              SELECT 5 + gift*2 + textbook*3 + settled*15 AS cp,
                     completed_at <= CURRENT_TIMESTAMP - INTERVAL 72 HOUR AS mature,
                     ROW_NUMBER() OVER (PARTITION BY partner_id, YEARWEEK(completed_at, 3)
                                        ORDER BY settled DESC, completed_at, exchange_id) AS nth
              FROM leaderboard_points WHERE user_id=? AND current_flag=1 AND points>0
            ) credits WHERE nth <= 2
            """;

    public Wallet wallet(long user) {
        long[] totals = db.queryForObject(CREDITS, (r,i) -> new long[]{r.getLong(1),r.getLong(2)}, user);
        List<Grant> inventory = db.query(GRANTS+" WHERE g.user_id=? ORDER BY g.id DESC",this::grant,user);
        // Gifts from the store hold their points while waiting, being prepared or once delivered
        Long gifts = db.queryForObject("""
                SELECT COALESCE(SUM(cost),0) FROM reward_redemptions
                WHERE user_id=? AND status IN ('PENDING','PROCESSING','DELIVERED')
                """, Long.class, user);
        long spent = inventory.stream().mapToLong(Grant::cost).sum() + (gifts == null ? 0 : gifts);
        return new Wallet(totals[0],totals[1],spent,catalog().stream().filter(Product::enabled).toList(),inventory);
    }

    void lockUser(long user) {
        if (db.queryForList("""
                SELECT id FROM users WHERE id=? AND is_active=1 AND is_verified=1
                AND NOT EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                    WHERE ur.user_id=? AND r.name='ROLE_ADMIN') FOR UPDATE
                """, Long.class,user,user).isEmpty()) throw ApiException.forbidden("Cần tài khoản sinh viên đã xác minh.");
    }

    private void event(long id,long actor,String action,String reason) {
        db.update("INSERT INTO reward_events(grant_id,actor_id,action,reason) VALUES (?,?,?,?)",id,actor,action,reason);
    }

    void issue(long user, Product product, LocalDate week, String origin, String key, int cost, long actor) {
        boolean ready = week != null;
        db.update("""
                INSERT INTO reward_grants(user_id,code,week_start,origin,source_key,cost,duration_days,state,expires_at)
                VALUES (?,?,?,?,?,?,?,?,TIMESTAMPADD(DAY,?,CURRENT_TIMESTAMP))
                """,user,product.code(),week,origin,key,cost,product.days(),ready?"READY":"OWNED",ready?7:product.days());
        long id = db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        event(id,actor,ready?"AWARD":cost>0?"REDEEM":"CONVERT",null);
    }

    public void redeem(long user,String code,int price,UUID requestId) {
        lockUser(user);
        String key = "shop-"+user+"-"+requestId;
        if (!db.queryForList("SELECT id FROM reward_grants WHERE source_key=?",Long.class,key).isEmpty()) return;
        Wallet wallet=wallet(user);
        Product p=wallet.catalog().stream().filter(x->x.code().equals(code) && x.cost()>0 && x.cost()==price)
                .findFirst().orElseThrow(()->ApiException.conflict("Vật phẩm hoặc giá đã thay đổi."));
        if (wallet.earned()-wallet.spent()<p.cost()) throw ApiException.conflict("Không đủ Campus Points.");
        if (!List.of("PROMO","PASS").contains(p.kind()) && wallet.grants().stream()
                .anyMatch(g->g.code().equals(code) && List.of("READY","OWNED").contains(g.state())))
            throw ApiException.conflict("Bạn đã có vật phẩm này.");
        issue(user,p,null,"Cửa hàng",key,p.cost(),user);
    }

    public void use(long user,long id,String action,Long item) {
        lockUser(user);
        Grant g=db.query(GRANTS+" WHERE g.user_id=? AND g.id=? FOR UPDATE",this::grant,user,id)
                .stream().findFirst().orElseThrow(()->ApiException.notFound("Không tìm thấy phần thưởng."));
        if ("CLAIM".equals(action) && g.state().equals("READY")) {
            db.update("""
                    UPDATE reward_grants SET state='OWNED',expires_at=TIMESTAMPADD(DAY,duration_days,CURRENT_TIMESTAMP)
                    WHERE id=?
                    """,id);
        } else if (!g.state().equals("OWNED")) {
            throw ApiException.conflict("Phần thưởng không còn khả dụng.");
        } else if (List.of("FRAME","THEME","BADGE").contains(g.kind()) && List.of("EQUIP","REMOVE").contains(action)) {
            if (action.equals("EQUIP")) {
                db.update("""
                        UPDATE reward_grants g JOIN reward_catalog c ON g.code=c.code SET g.equipped=0
                        WHERE g.user_id=? AND c.kind=? AND g.equipped=1
                        """,user,g.kind());
            }
            db.update("UPDATE reward_grants SET equipped=? WHERE id=?",action.equals("EQUIP"),id);
        } else if ("USE".equals(action) && g.kind().equals("PASS")) {
            if (!db.queryForList("""
                    SELECT id FROM reward_grants WHERE user_id=? AND code='FOREST'
                    AND state IN ('READY','OWNED') AND expires_at>CURRENT_TIMESTAMP
                    """, Long.class, user).isEmpty()) {
                throw ApiException.conflict("Bạn đang sở hữu chủ đề Rừng thông.");
            }
            Product theme=catalog().stream().filter(p->p.code().equals("FOREST") && p.enabled()).findFirst()
                    .orElseThrow(()->ApiException.conflict("Chủ đề tạm ngừng cấp."));
            issue(user,theme,null,"Đổi voucher","pass-"+id,0,user);
            db.update("UPDATE reward_grants SET state='USED' WHERE id=?",id);
        } else if ("USE".equals(action) && g.kind().equals("PROMO") && item!=null) {
            if (db.queryForList("""
                    SELECT id FROM items WHERE id=? AND user_id=? AND status='AVAILABLE'
                    AND NOT EXISTS (SELECT 1 FROM reward_grants WHERE item_id=? AND state='USED'
                                    AND promoted_until>CURRENT_TIMESTAMP) FOR UPDATE
                    """,Long.class,item,user,item).isEmpty()) throw ApiException.conflict("Tin không hợp lệ hoặc đang được giới thiệu.");
            db.update("""
                    UPDATE reward_grants SET state='USED',item_id=?,promoted_until=TIMESTAMPADD(HOUR,?,CURRENT_TIMESTAMP)
                    WHERE id=?
                    """,item,g.code().equals("FEATURE")?48:24,id);
        } else throw ApiException.badRequest("Thao tác không hợp lệ.");
        event(id,user,action,null);
    }

    public void revoke(long actor,long id,String reason) {
        if(reason==null || reason.isBlank() || reason.length()>255) throw ApiException.badRequest("Cần lý do thu hồi.");
        if(db.update("""
                UPDATE reward_grants SET state='REVOKED',equipped=0 WHERE id=? AND week_start IS NOT NULL
                AND (state IN ('READY','OWNED') AND expires_at>CURRENT_TIMESTAMP
                     OR state='USED' AND promoted_until>CURRENT_TIMESTAMP)
                """,id)!=1) throw ApiException.conflict("Chỉ thu hồi thưởng tuần còn hiệu lực.");
        event(id,actor,"REVOKE",reason.trim());
    }
}
