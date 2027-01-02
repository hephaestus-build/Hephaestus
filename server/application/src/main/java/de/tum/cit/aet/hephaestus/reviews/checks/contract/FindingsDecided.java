package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import java.util.List;
import java.util.UUID;

/**
 * An admin decided about a dispute, and with it withdrew Findings or gave them other words. It is published inside the
 * transaction that stores the decision and under the lock of the item.
 *
 * @param disputeId the dispute, which is decided once
 * @param findings a Finding whose question holds nobody responsible names nobody here. Who was told of it before is known
 *     to Mentoring
 */
public record FindingsDecided(long workspaceId, long itemId, UUID disputeId, List<FindingNews> findings) {
    public FindingsDecided {
        findings = List.copyOf(findings);
    }
}
