package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Labels, scan scopes and filters for recorded review assignments, including trials of draft practices. */
public interface ReviewPracticeAssignments {
    record AssignedPractice(String slug, PracticeEditedIn editedIn) {}

    /** The kind of item that a pinned version scans. A null kind means the version declares no scan. */
    record ScanScope(@Nullable String itemKind) {}

    /** A missing practice or one outside the workspace has no entry. */
    Map<Long, AssignedPractice> assignedPractices(long workspaceId, Set<Long> practiceIds);

    /** A missing version or one outside the workspace has no entry. */
    Map<Long, ScanScope> scanScopes(long workspaceId, Set<Long> versionIds);

    /** Both supplied slugs must match the same practice, even for a trial or a group hidden from standings. */
    Set<Long> matchingPracticeIds(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug);

    /** Pins whose review digest still matches their own practice in this workspace. */
    Set<Long> versionsWithCurrentDigest(long workspaceId, Set<Long> versionIds);
}
