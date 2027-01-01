package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Set;

/** Provider identities recorded by feedback delivery, in the workspace that reads the issue. */
public interface DeliveredIssueCommentLookup {
    Set<Long> findForIssue(long workspaceId, long issueId);

    /** The provider interprets its own action receipt handle. */
    record DeliveredComment(String externalRef) {}
}
