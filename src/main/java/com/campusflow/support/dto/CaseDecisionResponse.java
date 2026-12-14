package com.campusflow.support.dto;

import java.util.List;

/** @param warnings things staff must still do by hand (e.g. money that was already transferred) */
public record CaseDecisionResponse(StaffDealResponse deal, List<String> warnings) {
}
