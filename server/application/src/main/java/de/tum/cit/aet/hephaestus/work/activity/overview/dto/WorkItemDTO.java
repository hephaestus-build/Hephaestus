package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.hibernate.Hibernate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A pull request or issue, with what a developer needs to decide whether to open it. */
@Schema(description = "A pull request or issue")
public record WorkItemDTO(
        @NonNull @Schema(description = "Identifier of the pull request or issue")
        Long id,

        @NonNull @Schema(description = "Whether this is a pull request or an issue")
        WorkItemType type,

        @NonNull @Schema(description = "Current state") State state,

        @NonNull @Schema(description = "Whether the pull request is a draft; false for issues")
        Boolean isDraft,

        @Nullable @Schema(description = "The pull request's review decision, when the provider reported one")
        ReviewDecision reviewDecision,

        @Nullable @Schema(description = "What the checks said about the pull request's current head, when known")
        CheckState checks,

        @Nullable @Schema(description = "The repository") RepositoryInfoDTO repository,
        @Nullable @Schema(description = "The author") UserInfoDTO author,

        @Nullable @Schema(description = "When it was created")
        Instant createdAt,

        @Nullable @Schema(description = "When it was last updated")
        Instant updatedAt,

        @Nullable
        @Schema(
                description = "The pull request's reviewers besides its author, where each review stands; only open"
                        + " work lists them")
        List<ReviewerDTO> reviewers,

        @Nullable
        @Schema(
                description = "The member's teams the pull request asks for a review; only team review requests list"
                        + " them")
        List<TeamRefDTO> requestedTeams,

        @NonNull ProviderReference reference) {

    public enum WorkItemType {
        PULL_REQUEST,
        ISSUE
    }

    public record ActivityWorkReferenceDTO(
            @NonNull WorkItemType type,
            @NonNull State state,
            @NonNull Boolean isDraft,
            @NonNull ActivityRepositoryDTO repository,
            @NonNull ProviderReference reference) {}

    /** A proxy of Issue can represent a pull request in the same table. */
    public static WorkItemDTO from(
            Issue work,
            ScmReferences.Page page,
            @Nullable List<ReviewerDTO> reviewers,
            @Nullable List<TeamRefDTO> requestedTeams) {
        PullRequest change = Hibernate.unproxy(work) instanceof PullRequest pr ? pr : null;
        var kind = change == null ? ScmItemEvents.ISSUE : ScmItemEvents.PULL_REQUEST;
        var repository = work.getRepository();
        var info = repository == null ? null : RepositoryInfoDTO.from(repository, page, false, false);
        boolean draft = change != null && change.isDraft();
        boolean current = change != null
                && change.getHeadCheckSha() != null
                && Objects.equals(change.getHeadCheckSha(), change.getHeadRefOid());
        ProviderReference reference = repository == null
                        || info == null
                        || !repository.getProviderId().equals(work.getProviderId())
                ? ProviderReference.UNAVAILABLE
                : page.work(
                        work.getProviderId(),
                        work.getId(),
                        kind,
                        work.getNumber(),
                        work.getTitle(),
                        work.getHtmlUrl(),
                        draft,
                        info.reference());
        return new WorkItemDTO(
                work.getId(),
                change == null ? WorkItemType.ISSUE : WorkItemType.PULL_REQUEST,
                work.getState(),
                draft,
                change == null ? null : change.getReviewDecision(),
                change != null && current ? change.getHeadCheckState() : null,
                info,
                UserInfoDTO.fromUser(work.getAuthor(), page),
                work.getCreatedAt(),
                work.getUpdatedAt(),
                reviewers,
                requestedTeams,
                reference);
    }
}
