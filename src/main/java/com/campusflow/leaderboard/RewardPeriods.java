package com.campusflow.leaderboard;

import com.campusflow.common.exception.ApiException;
import com.campusflow.leaderboard.LeaderboardService.Board;
import com.campusflow.leaderboard.LeaderboardService.Standing;
import com.campusflow.leaderboard.RewardService.Product;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RewardPeriods {
    private final LeaderboardService boards;
    private final RewardService rewards;
    private final JdbcTemplate db;

    public record Winner(long userId,String name,String board,int rank,long score,Product product,int quantity,int partners) {}
    public record Preview(LocalDate week,Instant opens,boolean approved,String hold,String hash,
                          List<Winner> winners,List<Product> catalog) {}

    static LocalDate lastWeek() {
        return RankingRules.monday(LocalDate.now(RankingRules.ZONE)).minusWeeks(1);
    }

    @Scheduled(fixedDelayString="PT30M")
    public void draft() {
        db.update("INSERT IGNORE INTO reward_periods(week_start) VALUES (?)",lastWeek());
    }

    private static Timestamp start(LocalDate day) {
        return Timestamp.from(day.atStartOfDay(RankingRules.ZONE).toInstant());
    }

    @Transactional(readOnly=true)
    public Preview preview(LocalDate week) {
        if (week==null) week=lastWeek();
        if (!week.equals(RankingRules.monday(week)) || week.isAfter(lastWeek()) || week.isBefore(lastWeek().minusWeeks(51)))
            throw ApiException.badRequest("Chọn thứ Hai của một trong 52 tuần đã kết thúc.");
        var products=rewards.catalog();
        Instant opens=start(week.plusDays(10)).toInstant();
        boolean approved=!db.queryForList("SELECT week_start FROM reward_periods WHERE week_start=? AND approved_at IS NOT NULL",
                LocalDate.class,week).isEmpty();
        Timestamp refreshed=db.queryForObject("SELECT refreshed_at FROM leaderboard_sync WHERE id=1",Timestamp.class);
        String hold=null;
        if(approved) hold="Kỳ đã chốt. Xem vật phẩm đã cấp trong lịch sử.";
        else if(Instant.now().isBefore(opens)) hold="Đang chờ hết thời hạn khiếu nại 72 giờ.";
        else if(refreshed==null || refreshed.toInstant().isBefore(opens) || refreshed.toInstant().isBefore(Instant.now().minusSeconds(900)))
            hold="Đang chờ đồng bộ bảng xếp hạng.";
        else if(db.queryForObject("""
                SELECT COUNT(*) FROM disputes d JOIN exchange_requests e ON d.exchange_request_id=e.id
                WHERE d.status='OPEN' AND e.completed_at>=? AND e.completed_at<?
                """,Integer.class,start(week),start(week.plusWeeks(1)))>0) hold="Còn khiếu nại chưa giải quyết trong kỳ.";
        List<Winner> winners=new ArrayList<>();
        var partners = new java.util.HashMap<Long,Integer>();
        db.query("""
                SELECT user_id,COUNT(DISTINCT partner_id) FROM leaderboard_points
                WHERE current_flag=1 AND points>0 AND completed_at>=? AND completed_at<?
                GROUP BY user_id
                """, rs -> { partners.put(rs.getLong(1),rs.getInt(2)); }, start(week),start(week.plusWeeks(1)));
        if(!approved) {
            for(Board board:Board.values()) {
                var top=boards.standings(board,week,week.plusWeeks(1),null).stream().limit(board==Board.ACTIVE?10:1).toList();
                for(int i=0;i<top.size();i++) {
                    Standing s=top.get(i);
                    int rank=i+1;
                    switch(board) {
                        case ACTIVE -> {
                            String frame=switch(rank){case 1->"GOLD";case 2->"SILVER";case 3->"BRONZE";default->"RISING";};
                            add(winners,products,partners,s,board,rank,frame,1);
                            if(rank==1) add(winners,products,partners,s,board,rank,"FOREST",1);
                            if(rank<=3) add(winners,products,partners,s,board,rank,"BUMP",4-rank);
                        }
                        case COMMUNITY -> {
                            add(winners,products,partners,s,board,rank,"GREEN",1);
                            add(winners,products,partners,s,board,rank,"LEAF",1);
                        }
                        case TRADING -> {
                            add(winners,products,partners,s,board,rank,"DIAMOND",1);
                            add(winners,products,partners,s,board,rank,"FEATURE",1);
                        }
                    }
                }
                if(board==Board.ACTIVE && !top.isEmpty()) {
                    var streak=new HashSet<>(top.stream().map(Standing::id).toList());
                    for(int i=1;i<=2;i++) streak.retainAll(boards.standings(board,week.minusWeeks(i),week.minusWeeks(i-1),null)
                            .stream().limit(10).map(Standing::id).toList());
                    for(Standing s:top) if(streak.contains(s.id())) {
                        add(winners,products,partners,s,board,top.indexOf(s)+1,"STREAK",1);
                        add(winners,products,partners,s,board,top.indexOf(s)+1,"STAR",1);
                    }
                }
            }
        }
        if(hold==null && winners.isEmpty()) hold="Không có thưởng đủ điều kiện.";
        String hash=UUID.nameUUIDFromBytes((week.toString()+winners).getBytes(StandardCharsets.UTF_8)).toString();
        return new Preview(week,opens,approved,hold,hash,winners,products);
    }

    private void add(List<Winner> winners,List<Product> products,java.util.Map<Long,Integer> partners,Standing s,Board board,int rank,String code,int count) {
        int distinct=partners.getOrDefault(s.id(),0);
        products.stream().filter(p->p.code().equals(code)&&p.enabled()&&distinct>=p.minPartners()).findFirst()
                .ifPresent(p->winners.add(new Winner(s.id(),s.name(),board.name(),rank,s.score(),p,count,distinct)));
    }

    @Transactional
    public void approve(long actor,LocalDate week,String hash) {
        db.queryForObject("SELECT id FROM leaderboard_sync WHERE id=1 FOR UPDATE",Integer.class);
        Preview p=preview(week);
        if (p.hold()!=null) throw ApiException.conflict(p.hold());
        if (!p.hash().equals(hash)) throw ApiException.conflict("Kết quả đã thay đổi. Hãy tải lại và kiểm tra.");
        db.update("INSERT IGNORE INTO reward_periods(week_start) VALUES (?)",week);
        db.update("UPDATE reward_periods SET approved_at=CURRENT_TIMESTAMP,approved_by=?,preview_hash=? WHERE week_start=?",
                actor,hash,week);
        for(Winner w:p.winners()) {
            String origin=week+" · "+w.board()+" #"+w.rank()+" · "+w.score()+" · "+w.partners()+" đối tác";
            for(int i=0;i<w.quantity();i++) {
                String key=week+"-"+w.userId()+"-"+w.product().code()+"-"+i;
                rewards.issue(w.userId(),w.product(),week,origin,key,0,actor);
            }
        }
    }
}
