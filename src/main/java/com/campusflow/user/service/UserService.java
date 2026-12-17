package com.campusflow.user.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.storage.FileStorage;
import com.campusflow.storage.ImageProcessor;
import com.campusflow.storage.ImageProcessor.ProcessedImage;
import com.campusflow.storage.StoredFileCleanup;
import com.campusflow.user.dto.NotificationSettingsRequest;
import com.campusflow.review.repository.ReviewRepository;
import com.campusflow.user.dto.PublicProfileResponse;
import com.campusflow.user.dto.UpdateProfileRequest;
import com.campusflow.user.dto.UserResponse;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import com.campusflow.follow.repository.UserFollowRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class UserService {

    private static final int AVATAR_SIZE = 400;

    private final ExchangeRequestRepository exchangeRepository;
    private final UserFollowRepository followRepository;
    private final UserRepository userRepository;
    private final ImageProcessor imageProcessor;
    private final FileStorage fileStorage;
    private final StoredFileCleanup storedFileCleanup;
    private final ReviewRepository reviewRepository;

    @Transactional(readOnly = true)
    public UserResponse getById(Long id) {
        return UserResponse.from(getActiveUser(id));
    }

    @Transactional(readOnly = true)
    public PublicProfileResponse getPublicProfile(Long id) {
        long via = 0;
        long inPerson = 0;
        long unconfirmed = 0;
        for (ReviewRepository.KindCount count : reviewRepository.countByKind(id)) {
            switch (count.getKind()) {
                case VIA_CAMPUSFLOW -> via = count.getCount();
                case IN_PERSON -> inPerson = count.getCount();
                case UNCONFIRMED -> unconfirmed = count.getCount();
            }
        }
        User user = getActiveUser(id);
        var counts = exchangeRepository.verifiedCounts(id);
        return PublicProfileResponse.from(user, followRepository.countByIdFollowedId(id),
                new PublicProfileResponse.ReviewBreakdown(via, inPerson, unconfirmed), counts.getDeals(), counts.getGifts());
    }

    @Transactional
    public void updateBio(Long userId, String bio) {
        getActiveUser(userId).setBio(blankToNull(bio));
    }

    @Transactional
    public void updateCover(Long userId, MultipartFile file) {
        User user = getActiveUser(userId);
        String oldUrl = user.getCoverUrl();
        if (file == null) {
            user.setCoverUrl(null);
        } else {
            ProcessedImage cover = imageProcessor.processSingle(file, 1600);
            String url = fileStorage.store("covers", cover.content(), cover.extension());
            storedFileCleanup.deleteOnRollback(List.of(url));
            user.setCoverUrl(url);
        }
        if (oldUrl != null) {
            storedFileCleanup.deleteAfterCommit(List.of(oldUrl));
        }
    }

    @Transactional
    public UserResponse updateProfile(Long userId, UpdateProfileRequest request) {
        User user = getActiveUser(userId);
        user.setFullName(request.fullName().trim());
        user.setStudentId(blankToNull(request.studentId()));
        user.setPhoneNumber(blankToNull(request.phoneNumber()));
        return UserResponse.from(user);
    }

    @Transactional
    public UserResponse updateAvatar(Long userId, MultipartFile file) {
        User user = getActiveUser(userId);
        ProcessedImage avatar = imageProcessor.processSingle(file, AVATAR_SIZE);
        String url = fileStorage.store("avatars", avatar.content(), avatar.extension());
        storedFileCleanup.deleteOnRollback(List.of(url));

        String oldUrl = user.getAvatarUrl();
        user.setAvatarUrl(url);
        if (oldUrl != null) {
            storedFileCleanup.deleteAfterCommit(List.of(oldUrl));
        }
        return UserResponse.from(user);
    }

    @Transactional
    public UserResponse updateNotificationSettings(Long userId, NotificationSettingsRequest request) {
        User user = getActiveUser(userId);
        user.setEmailNotifications(request.emailNotifications());
        return UserResponse.from(user);
    }

    /** Deactivated accounts are treated as not existing. */
    private User getActiveUser(Long id) {
        return userRepository.findById(id)
                .filter(User::isActive)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
