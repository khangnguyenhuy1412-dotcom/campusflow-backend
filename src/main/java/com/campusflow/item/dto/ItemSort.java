package com.campusflow.item.dto;

import org.springframework.data.domain.Sort;

/** Whitelisted sort options, so clients cannot sort by arbitrary (or non-indexed) columns. */
public enum ItemSort {
    /** Recently posted or bumped listings first. */
    NEWEST(Sort.by(Sort.Direction.DESC, "bumpedAt")),
    OLDEST(Sort.by(Sort.Direction.ASC, "bumpedAt")),
    PRICE_ASC(Sort.by(Sort.Direction.ASC, "price").and(Sort.by(Sort.Direction.DESC, "bumpedAt"))),
    PRICE_DESC(Sort.by(Sort.Direction.DESC, "price").and(Sort.by(Sort.Direction.DESC, "bumpedAt")));

    private final Sort sort;

    ItemSort(Sort sort) {
        this.sort = sort;
    }

    public Sort toSort() {
        return sort.and(Sort.by(Sort.Direction.DESC, "id"));
    }
}
