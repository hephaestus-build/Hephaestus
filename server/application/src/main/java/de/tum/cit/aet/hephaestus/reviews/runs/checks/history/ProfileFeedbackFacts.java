package de.tum.cit.aet.hephaestus.reviews.runs.checks.history;

import java.util.Collection;
import java.util.Map;
import org.springframework.modulith.NamedInterface;

/** The developer's Practice page feedback that the profile counts. Mentoring owns feedback and how it closes. */
@NamedInterface(name = "profile", propagate = false)
public interface ProfileFeedbackFacts {
    /** Each developer's open Practice page feedback now, as the developer's own page counts it. */
    Map<Long, Integer> countOpen(long workspaceId, Collection<Long> developerIds);
}
