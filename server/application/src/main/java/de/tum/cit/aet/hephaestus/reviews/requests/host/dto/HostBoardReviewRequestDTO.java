package de.tum.cit.aet.hephaestus.reviews.requests.host.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/**
 * An editor host asks for the review of a version that its member sent, with the Workflows that the member
 * chose. It needs no request key: each version has one review for each set of Workflow versions, so a repeat returns
 * the same review.
 */
public record HostBoardReviewRequestDTO(
        @NotNull @NonNull UUID versionId,
        @NotEmpty @Size(max = MAX_WORKFLOWS) @NonNull List<@NotNull @Size(max = 64) String> workflows) {
    /** The host lists the Workflows for boards, and a member can choose all of a usual list. */
    public static final int MAX_WORKFLOWS = 50;
}
