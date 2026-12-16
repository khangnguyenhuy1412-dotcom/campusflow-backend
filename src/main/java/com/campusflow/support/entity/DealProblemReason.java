package com.campusflow.support.entity;

/** Why a participant reports a problem about a deal; shown to staff and in the ticket subject. */
public enum DealProblemReason {
    NO_SHOW("Không đến hẹn"),
    NOT_AS_DESCRIBED("Đồ không đúng mô tả"),
    WANT_REFUND("Muốn hủy và nhận lại tiền"),
    WRONG_AMOUNT("Chuyển nhầm số tiền"),
    NOT_RECEIVED("Chưa nhận được hàng"),
    DAMAGED_IN_TRANSIT("Hàng hư hỏng khi vận chuyển"),
    WRONG_ITEM("Gửi sai món"),
    /** The other side acts in bad faith: agrees and vanishes, fake listing or order, harassment over the deal. */
    BAD_FAITH("Bên kia cố tình phá"),
    /** The giver says a returned item came back wrong or damaged (needs their photo of opening it). */
    RETURN_MISMATCH("Hàng trả về không đúng"),
    OTHER("Vấn đề khác");

    private final String label;

    DealProblemReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
