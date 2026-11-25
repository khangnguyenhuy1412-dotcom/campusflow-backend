package com.campusflow.dispute.event;

import com.campusflow.dispute.entity.Dispute;

/**
 * Published inside the moderator's transaction when a complaint is decided. The payment feature
 * listens to it: a decision for the buyer refunds a held escrow payment.
 */
public record DisputeResolvedEvent(Dispute dispute, boolean buyerWins) {
}
