package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Set;

/** Provider identities recorded by feedback delivery, across workspaces monitoring the same issue. */
public interface DeliveredIssueCommentLookup {
    Set<Long> findForIssue(long issueId, ItemKind kind);

    /** The provider interprets its own action receipt handle. */
    record DeliveredComment(String externalRef) {}
}
