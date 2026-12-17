package com.campusflow.user.dto;

import java.util.List;

public record BadgeResponse(String code, String name, String description, boolean earned, int progress, int target,
        Integer pinOrder, List<Condition> conditions) {

    public record Condition(String label, double value, double target) {
        public boolean met() {
            return value >= target;
        }
    }

    public BadgeResponse publicView() {
        return new BadgeResponse(code, name, description, true, target, target, pinOrder, List.of());
    }
}
