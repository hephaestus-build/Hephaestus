package de.tum.cit.aet.hephaestus.reviews.profile;

import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution.Work;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * One result that a feedback card shows, as the profile names it: the work it judged and its practice as the practice
 * reads now. A practice outside every group has no group slug or name.
 */
@NamedInterface(name = "profile", propagate = false)
public record ProfileEvidence(
        Work work,
        String practiceSlug,
        @Nullable String practiceName,
        @Nullable String groupSlug,
        @Nullable String groupName) {}
