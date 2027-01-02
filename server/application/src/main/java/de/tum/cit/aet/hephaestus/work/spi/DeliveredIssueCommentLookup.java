package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Provider identities recorded by feedback delivery, across workspaces monitoring the same issue. */
public interface DeliveredIssueCommentLookup {
    Set<Long> findForIssue(long issueId, ItemKind kind);

    /** The provider adapter interprets the recorded identity and permalink. */
    record DeliveredComment(String externalRef, @Nullable String url) {}
}
