package com.campusflow.exchange.entity;

/**
 * Why a receiver sends an item back. Any reason is accepted (the receiver pays the return postage);
 * the reason is kept for statistics and shown to the giver.
 */
public enum ReturnReason {
    NOT_AS_DESCRIBED("Không đúng mô tả"),
    DAMAGED("Hư hỏng"),
    WRONG_ITEM("Sai món"),
    NOT_WORKING("Không dùng được"),
    CHANGED_MIND("Đổi ý"),
    OTHER("Lý do khác");

    private final String label;

    ReturnReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
