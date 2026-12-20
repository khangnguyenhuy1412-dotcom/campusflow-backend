package com.campusflow.leaderboard;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.notification.entity.NotificationType;
import com.campusflow.notification.service.NotificationDraft;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.support.service.SupportService;
import com.campusflow.user.repository.UserRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gifts admins put in the Campus Points store (a voucher, a book, a cash prize...). Redeeming holds the
 * points and one unit of stock at once; an admin then takes the request up, which opens a support
 * ticket to the student to arrange the hand-over, and finally marks it delivered. Rejected (staff) or
 * cancelled (student, before anyone took it up) requests give the points and the stock back.
 * Because a gift can be worth real money, every redemption goes through a person, the student must have
 * finished verified deals with several different people, and each gift has a per-30-days limit.
 */
@Service
@Transactional
@RequiredArgsConstructor
public class GiftService {

    /** Statuses that keep the points spent (and the stock taken). */
    static final Set<String> HOLDING = Set.of("PENDING", "PROCESSING", "DELIVERED");
    private static final int PAGE = 30;

    private final JdbcTemplate db;
    private final RewardService rewards;
    private final SupportService support;
    private final NotificationService notifications;
    private final AuditService audit;
    private final UserRepository users;

    public record Gift(long id, String name, String description, int cost, Integer stock, int perUserLimit,
            int minPartners, boolean enabled) {
    }

    public record GiftInput(String name, String description, Integer cost, Integer stock, Integer perUserLimit,
            Integer minPartners, Boolean enabled) {
    }

    public record Redemption(long id, long giftId, String giftName, long userId, String userName, String userEmail,
            String userPhone, int cost, String status, String userNote, String adminNote, Long handledBy,
            Long ticketId, Instant createdAt, Instant updatedAt) {
    }

    /** What a student sees: the gifts on offer, how many distinct partners they have, and their requests. */
    public record StudentView(List<Gift> gifts, int partners, List<Redemption> redemptions) {
    }

    public record AdminView(long waiting, List<Gift> gifts, List<Redemption> redemptions) {
    }

    public record Decision(String status, String note) {
    }

    // ------------------------------------------------------------------ student

    @Transactional(readOnly = true)
    public StudentView forStudent(long userId) {
        return new StudentView(
                db.query("SELECT * FROM reward_gifts WHERE enabled = 1 ORDER BY cost, id", this::gift),
                partners(userId),
                db.query(REDEMPTIONS + " WHERE r.user_id = ? ORDER BY r.id DESC LIMIT 50", this::redemption, userId));
    }

    public long redeem(long userId, long giftId, int price, UUID key, String note) {
        if (key == null) {
            throw ApiException.badRequest("Thiếu mã yêu cầu.");
        }
        rewards.lockUser(userId);
        List<Long> existing = db.queryForList("SELECT id FROM reward_redemptions WHERE user_id = ? AND request_key = ?",
                Long.class, userId, key.toString());
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        Gift gift = db.query("SELECT * FROM reward_gifts WHERE id = ? FOR UPDATE", this::gift, giftId).stream()
                .findFirst().orElseThrow(() -> ApiException.notFound("Không tìm thấy quà."));
        if (!gift.enabled()) {
            throw ApiException.conflict("Quà này đang tạm ngừng đổi.");
        }
        if (gift.cost() != price) {
            throw ApiException.conflict("Giá quà vừa thay đổi, hãy xem lại trước khi đổi.");
        }
        if (gift.stock() != null && gift.stock() < 1) {
            throw ApiException.conflict("Quà đã hết.");
        }
        Integer recent = db.queryForObject("""
                SELECT COUNT(*) FROM reward_redemptions WHERE user_id = ? AND gift_id = ?
                AND status IN ('PENDING', 'PROCESSING', 'DELIVERED') AND created_at > NOW() - INTERVAL 30 DAY
                """, Integer.class, userId, giftId);
        if (recent != null && recent >= gift.perUserLimit()) {
            throw ApiException.conflict("Bạn đã đổi quà này " + gift.perUserLimit() + " lần trong 30 ngày qua.");
        }
        if (partners(userId) < gift.minPartners()) {
            throw ApiException.conflict("Cần giao dịch đã xác nhận với ít nhất " + gift.minPartners()
                    + " người khác nhau để đổi quà này.");
        }
        RewardService.Wallet wallet = rewards.wallet(userId);
        if (wallet.earned() - wallet.spent() < gift.cost()) {
            throw ApiException.conflict("Không đủ Campus Points.");
        }
        if (gift.stock() != null) {
            db.update("UPDATE reward_gifts SET stock = stock - 1 WHERE id = ?", giftId);
        }
        db.update("INSERT INTO reward_redemptions (gift_id, user_id, cost, request_key, user_note) VALUES (?, ?, ?, ?, ?)",
                giftId, userId, gift.cost(), key.toString(), clean(note, 300, "Ghi chú"));
        return db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    /** The student changes their mind while no admin has taken the request up. */
    public void cancel(long userId, long id) {
        Redemption r = lock(id);
        if (r.userId() != userId) {
            throw ApiException.notFound("Không tìm thấy yêu cầu đổi quà.");
        }
        if (!r.status().equals("PENDING")) {
            throw ApiException.conflict("Ban quản trị đã tiếp nhận yêu cầu, không thể hủy nữa.");
        }
        giveBack(r, "CANCELLED", null, null);
    }

    // ------------------------------------------------------------------ admin

    @Transactional(readOnly = true)
    public AdminView forAdmin(String status, int page) {
        String filter = status != null && Set.of("PENDING", "PROCESSING", "DELIVERED", "REJECTED", "CANCELLED")
                .contains(status) ? status : null;
        long waiting = db.queryForObject("SELECT COUNT(*) FROM reward_redemptions WHERE status = 'PENDING'", Long.class);
        return new AdminView(waiting,
                db.query("SELECT * FROM reward_gifts ORDER BY enabled DESC, cost, id", this::gift),
                db.query(REDEMPTIONS + """
                         WHERE (? IS NULL OR r.status = ?)
                        ORDER BY CASE WHEN r.status IN ('PENDING', 'PROCESSING') THEN 0 ELSE 1 END,
                                 CASE WHEN r.status IN ('PENDING', 'PROCESSING') THEN r.id ELSE -r.id END
                        LIMIT ? OFFSET ?
                        """, this::redemption, filter, filter, PAGE, Math.max(page, 0) * PAGE));
    }

    public long save(long adminId, Long id, GiftInput input) {
        String name = clean(input.name(), 100, "Tên quà");
        if (name == null) {
            throw ApiException.badRequest("Nhập tên quà.");
        }
        String description = clean(input.description(), 500, "Mô tả");
        int cost = range(input.cost(), 1, 1_000_000, "Giá điểm");
        Integer stock = input.stock() == null ? null : range(input.stock(), 0, 100_000, "Số lượng");
        int limit = range(input.perUserLimit() == null ? 1 : input.perUserLimit(), 1, 100, "Giới hạn mỗi người");
        int partners = range(input.minPartners() == null ? 3 : input.minPartners(), 1, 100, "Số người đã giao dịch");
        boolean enabled = input.enabled() == null || input.enabled();
        long giftId;
        if (id == null) {
            db.update("""
                    INSERT INTO reward_gifts (name, description, cost, stock, per_user_limit, min_partners, enabled, created_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, name, description, cost, stock, limit, partners, enabled, adminId);
            giftId = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        } else if (db.update("""
                UPDATE reward_gifts SET name = ?, description = ?, cost = ?, stock = ?, per_user_limit = ?,
                       min_partners = ?, enabled = ? WHERE id = ?
                """, name, description, cost, stock, limit, partners, enabled, id) == 1) {
            giftId = id;
        } else {
            throw ApiException.notFound("Không tìm thấy quà.");
        }
        audit.record(adminId, AuditAction.GIFT_CONFIGURED, "GIFT", giftId,
                name + ": " + cost + " điểm, kho " + (stock == null ? "không giới hạn" : stock) + (enabled ? "" : ", tạm ngừng"));
        return giftId;
    }

    /**
     * PENDING -> PROCESSING (opens a support ticket to the student) or REJECTED;
     * PROCESSING -> DELIVERED or REJECTED. Rejecting needs a reason and gives the points back.
     */
    public void decide(long adminId, long id, Decision decision) {
        Redemption r = lock(id);
        String next = decision.status() == null ? "" : decision.status();
        String note = clean(decision.note(), 300, "Ghi chú");
        boolean allowed = switch (r.status()) {
            case "PENDING" -> next.equals("PROCESSING") || next.equals("REJECTED");
            case "PROCESSING" -> next.equals("DELIVERED") || next.equals("REJECTED");
            default -> false;
        };
        if (!allowed) {
            throw ApiException.conflict("Yêu cầu đã đổi trạng thái, hãy tải lại trang.");
        }
        if (next.equals("REJECTED") && note == null) {
            throw ApiException.badRequest("Nhập lý do từ chối để gửi cho sinh viên.");
        }
        switch (next) {
            case "PROCESSING" -> {
                String message = "Chào bạn, ban quản trị đã nhận yêu cầu đổi quà \"" + r.giftName() + "\" (" + r.cost()
                        + " Campus Points). Bạn hãy trả lời tin nhắn này với thông tin cần thiết để nhận quà"
                        + " (ví dụ: thời gian, địa điểm nhận hoặc tài khoản ngân hàng nếu quà là tiền)."
                        + (note == null ? "" : "\n\n" + note);
                long ticketId = support.openByStaff(adminId, r.userId(), "Nhận quà: " + r.giftName(), message, null, null).id();
                db.update("UPDATE reward_redemptions SET status = 'PROCESSING', handled_by = ?, ticket_id = ?, admin_note = ? WHERE id = ?",
                        adminId, ticketId, note, id);
            }
            case "DELIVERED" -> db.update(
                    "UPDATE reward_redemptions SET status = 'DELIVERED', handled_by = ?, admin_note = COALESCE(?, admin_note) WHERE id = ?",
                    adminId, note, id);
            default -> giveBack(r, "REJECTED", adminId, note);
        }
        audit.record(adminId, AuditAction.GIFT_REDEMPTION_DECIDED, "GIFT_REDEMPTION", id,
                next + ": " + r.giftName() + " cho #" + r.userId() + (note == null ? "" : " - " + note));
        String title = switch (next) {
            case "PROCESSING" -> "Ban quản trị đang chuẩn bị quà \"" + r.giftName() + "\"";
            case "DELIVERED" -> "Đã trao quà \"" + r.giftName() + "\"";
            default -> "Yêu cầu đổi quà \"" + r.giftName() + "\" bị từ chối";
        };
        String body = switch (next) {
            case "PROCESSING" -> "Mở mục Hỗ trợ để trao đổi cách nhận quà với ban quản trị.";
            case "DELIVERED" -> "Cảm ơn bạn đã đóng góp cho cộng đồng CampusFlow.";
            default -> r.cost() + " Campus Points đã được hoàn lại. Lý do: " + note;
        };
        notifications.create(new NotificationDraft(users.getReferenceById(r.userId()),
                NotificationType.GIFT_REDEMPTION_UPDATED, title, body, null, null, null));
    }

    // ------------------------------------------------------------------ helpers

    /** Distinct people the student finished verified deals with: farming points alone with one friend is not enough. */
    int partners(long userId) {
        Integer count = db.queryForObject("""
                SELECT COUNT(DISTINCT partner_id) FROM leaderboard_points WHERE user_id = ? AND current_flag = 1 AND points > 0
                """, Integer.class, userId);
        return count == null ? 0 : count;
    }

    private void giveBack(Redemption r, String status, Long adminId, String note) {
        db.update("UPDATE reward_redemptions SET status = ?, handled_by = COALESCE(?, handled_by), admin_note = ? WHERE id = ?",
                status, adminId, note, r.id());
        db.update("UPDATE reward_gifts SET stock = stock + 1 WHERE id = ? AND stock IS NOT NULL", r.giftId());
    }

    private Redemption lock(long id) {
        return db.query(REDEMPTIONS + " WHERE r.id = ? FOR UPDATE", this::redemption, id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu đổi quà."));
    }

    private static final String REDEMPTIONS = """
            SELECT r.*, g.name AS gift_name, u.full_name, u.email, u.phone_number
            FROM reward_redemptions r JOIN reward_gifts g ON g.id = r.gift_id JOIN users u ON u.id = r.user_id
            """;

    private Gift gift(ResultSet rs, int i) throws SQLException {
        int value = rs.getInt("stock");
        // wasNull() refers to the last column read, so check it before reading anything else
        Integer stock = rs.wasNull() ? null : value;
        return new Gift(rs.getLong("id"), rs.getString("name"), rs.getString("description"), rs.getInt("cost"),
                stock, rs.getInt("per_user_limit"), rs.getInt("min_partners"), rs.getBoolean("enabled"));
    }

    private Redemption redemption(ResultSet rs, int i) throws SQLException {
        long handledBy = rs.getLong("handled_by");
        Long handler = rs.wasNull() ? null : handledBy;
        long ticket = rs.getLong("ticket_id");
        Long ticketId = rs.wasNull() ? null : ticket;
        return new Redemption(rs.getLong("id"), rs.getLong("gift_id"), rs.getString("gift_name"), rs.getLong("user_id"),
                rs.getString("full_name"), rs.getString("email"), rs.getString("phone_number"), rs.getInt("cost"),
                rs.getString("status"), rs.getString("user_note"), rs.getString("admin_note"), handler, ticketId,
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    private static String clean(String value, int max, String label) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.length() > max) {
            throw ApiException.badRequest(label + " tối đa " + max + " ký tự.");
        }
        return trimmed;
    }

    private static int range(Integer value, int min, int max, String label) {
        if (value == null || value < min || value > max) {
            throw ApiException.badRequest(label + " phải từ " + min + " đến " + max + ".");
        }
        return value;
    }
}
