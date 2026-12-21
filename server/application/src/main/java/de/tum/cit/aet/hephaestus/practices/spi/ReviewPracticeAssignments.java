package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Map;
import java.util.Set;

/** Labels for recorded review assignments, including trials of draft practices. */
public interface ReviewPracticeAssignments {
    record AssignedPractice(String slug, PracticeEditedIn editedIn) {}

    /** A missing practice or one outside the workspace has no entry. */
    Map<Long, AssignedPractice> assignedPractices(long workspaceId, Set<Long> practiceIds);
}
