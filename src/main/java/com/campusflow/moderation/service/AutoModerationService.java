package com.campusflow.moderation.service;

import com.campusflow.comment.entity.ItemComment;
import com.campusflow.item.entity.Item;
import com.campusflow.moderation.entity.Report;
import com.campusflow.moderation.entity.ReportTargetType;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.moderation.service.ContentFilter.Screening;
import com.campusflow.review.entity.Review;
import com.campusflow.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Files automatic reports for content the {@link ContentFilter} flagged. They land in the normal
 * moderation queue, marked as automatic, with the matched words in the details. One open automatic
 * report per target is enough: editing the same listing again does not add more.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutoModerationService {

    private final ReportRepository reportRepository;

    public void flagItem(Item item, Screening screening) {
        file(screening, ReportTargetType.ITEM, item, null, null, item.getOwner(), "tin đăng");
    }

    public void flagComment(ItemComment comment, Screening screening) {
        file(screening, ReportTargetType.COMMENT, null, null, comment, comment.getAuthor(), "bình luận");
    }

    public void flagReview(Review review, Screening screening) {
        file(screening, ReportTargetType.REVIEW, null, review, null, review.getReviewer(), "đánh giá");
    }

    /** Wanted posts cannot be reported on their own, so the report is about their author. */
    public void flagWantedPost(Long postId, User author, Screening screening) {
        file(screening, ReportTargetType.USER, null, null, null, author, "tin tìm đồ #" + postId);
    }

    private void file(Screening screening, ReportTargetType type, Item item, Review review, ItemComment comment,
            User targetUser, String where) {
        if (!screening.isFlagged()) {
            return;
        }
        if (reportRepository.existsOpenAutomatic(type, item == null ? null : item.getId(),
                review == null ? null : review.getId(), comment == null ? null : comment.getId(), targetUser.getId())) {
            return;
        }
        reportRepository.save(Report.builder()
                .automatic(true)
                .targetType(type)
                .targetItem(item)
                .targetReview(review)
                .targetComment(comment)
                .targetUser(targetUser)
                .reason(screening.flagged().getFirst().reason())
                .details("Hệ thống tự phát hiện từ khóa \"" + screening.phrases() + "\" trong " + where + ".")
                .build());
        log.info("Automatic report on {} of user {}: {}", where, targetUser.getId(), screening.phrases());
    }
}
