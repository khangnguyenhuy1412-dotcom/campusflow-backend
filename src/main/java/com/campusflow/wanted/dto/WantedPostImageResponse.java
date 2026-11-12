package com.campusflow.wanted.dto;

import com.campusflow.wanted.entity.WantedPostImage;

public record WantedPostImageResponse(Long id, String url, String thumbnailUrl) {

    public static WantedPostImageResponse from(WantedPostImage image) {
        return new WantedPostImageResponse(image.getId(), image.getImageUrl(), image.getThumbnailUrl());
    }
}
