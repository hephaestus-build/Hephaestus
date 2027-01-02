package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.util.List;
import java.util.UUID;

/**
 * A run that completed stored what it found about an item. It is published once for each such run, also when it found
 * nothing, inside the transaction that stores the Findings and under the lock of the item. The exception of a listener
 * that runs in that transaction takes them back. A trial publishes nothing.
 *
 * @param itemVersion the version of the item that the run read
 * @param findings what the run said, and what it said no more. A Finding of a question that the run did not answer is
 *     missing
 */
public record FindingsAdmitted(
        long workspaceId,
        long itemId,
        UUID reviewId,
        UUID runId,
        @ContentFree String itemVersion,
        List<FindingNews> findings) {
    public FindingsAdmitted {
        findings = List.copyOf(findings);
    }
}
