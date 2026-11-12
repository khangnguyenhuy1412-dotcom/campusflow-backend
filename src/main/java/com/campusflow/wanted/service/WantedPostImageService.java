package com.campusflow.wanted.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.storage.FileStorage;
import com.campusflow.storage.ImageProcessor;
import com.campusflow.storage.ImageProcessor.ProcessedImageSet;
import com.campusflow.storage.StoredFileCleanup;
import com.campusflow.wanted.dto.WantedPostImageResponse;
import com.campusflow.wanted.entity.WantedPost;
import com.campusflow.wanted.entity.WantedPostImage;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** Photos of what a student is looking for (e.g. a textbook cover), so others recognise it. */
@Service
@RequiredArgsConstructor
public class WantedPostImageService {

    public static final int MAX_IMAGES_PER_POST = 3;
    private static final int FULL_SIZE = 1600;
    private static final int THUMBNAIL_SIZE = 400;
    private static final String FOLDER = "wanted";

    private final WantedPostService wantedPostService;
    private final ImageProcessor imageProcessor;
    private final FileStorage fileStorage;
    private final StoredFileCleanup storedFileCleanup;
    private final EntityManager entityManager;

    @Transactional
    public List<WantedPostImageResponse> upload(Long userId, Long postId, List<MultipartFile> files) {
        WantedPost post = lockOwnedOpenPost(userId, postId);
        if (files == null || files.isEmpty()) {
            throw ApiException.badRequest("No files were uploaded");
        }
        if (post.getImages().size() + files.size() > MAX_IMAGES_PER_POST) {
            throw ApiException.badRequest("A post can have at most " + MAX_IMAGES_PER_POST + " images");
        }

        // Validate every file first, so nothing is stored if one of them is invalid
        List<ProcessedImageSet> processed = files.stream()
                .map(file -> imageProcessor.process(file, FULL_SIZE, THUMBNAIL_SIZE))
                .toList();

        List<String> storedUrls = new ArrayList<>();
        storedFileCleanup.deleteOnRollback(storedUrls);
        int nextOrder = post.getImages().stream().mapToInt(WantedPostImage::getSortOrder).max().orElse(-1) + 1;
        for (ProcessedImageSet image : processed) {
            String url = fileStorage.store(FOLDER, image.full().content(), image.full().extension());
            storedUrls.add(url);
            String thumbnailUrl = fileStorage.store(FOLDER, image.thumbnail().content(), image.thumbnail().extension());
            storedUrls.add(thumbnailUrl);
            post.getImages().add(WantedPostImage.builder()
                    .wantedPost(post)
                    .imageUrl(url)
                    .thumbnailUrl(thumbnailUrl)
                    .sortOrder(nextOrder++)
                    .build());
        }
        entityManager.flush(); // assigns ids to the new images
        return toResponses(post);
    }

    @Transactional
    public List<WantedPostImageResponse> delete(Long userId, Long postId, Long imageId) {
        WantedPost post = lockOwnedOpenPost(userId, postId);
        WantedPostImage image = post.getImages().stream()
                .filter(candidate -> candidate.getId().equals(imageId))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Image not found"));
        post.getImages().remove(image);
        storedFileCleanup.deleteAfterCommit(List.of(image.getImageUrl(), image.getThumbnailUrl()));
        return toResponses(post);
    }

    /** The row lock makes two uploads at the same moment wait for each other, so both see the real count. */
    private WantedPost lockOwnedOpenPost(Long userId, Long postId) {
        WantedPost post = wantedPostService.getOwnedOpenPost(userId, postId);
        // Re-read under the lock: another request may have added images before we got it
        entityManager.refresh(post, LockModeType.PESSIMISTIC_WRITE);
        return post;
    }

    private static List<WantedPostImageResponse> toResponses(WantedPost post) {
        return post.getImages().stream().map(WantedPostImageResponse::from).toList();
    }
}
