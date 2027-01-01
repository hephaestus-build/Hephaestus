package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.PostgresStringUtils;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.Label;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.Milestone;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Base class for GitHub entity processors with shared helper methods.
 * <p>
 * Provides common functionality for finding or creating related entities
 * (users, labels, milestones) that is shared between Issue and PullRequest
 * processors.
 * <p>
 * <b>Design rationale:</b> These operations are identical across processors,
 * extracting them eliminates duplication and ensures consistent behavior.
 */
@Slf4j
public abstract class BaseGitHubProcessor {

    protected final ProviderUserRepository userRepository;
    protected final @Nullable LabelRepository labelRepository;
    protected final @Nullable MilestoneRepository milestoneRepository;
    private final GitHubUserProcessor gitHubUserProcessor;

    protected BaseGitHubProcessor(
            ProviderUserRepository userRepository,
            @Nullable LabelRepository labelRepository,
            @Nullable MilestoneRepository milestoneRepository,
            GitHubUserProcessor gitHubUserProcessor) {
        this.userRepository = userRepository;
        this.labelRepository = labelRepository;
        this.milestoneRepository = milestoneRepository;
        this.gitHubUserProcessor = gitHubUserProcessor;
    }

    /**
     * Find an existing user or create a new one from the DTO.
     * <p>
     * Delegates to {@link GitHubUserProcessor#findOrCreate(GitHubUserDTO, Long)} which handles
     * login conflicts (uk_provider_user_login) gracefully via INSERT ON CONFLICT DO NOTHING
     * and automatic login conflict resolution.
     *
     * @param dto the GitHub user DTO
     * @param serverId the git provider ID for multi-provider scoping
     */
    @Nullable
    protected ProviderUser findOrCreateUser(GitHubUserDTO dto, Long serverId) {
        return gitHubUserProcessor.findOrCreate(dto, serverId);
    }

    /** As {@link #findOrCreateUser}, for the author of an item (#6208). */
    @Nullable
    protected ProviderUser findOrCreateAuthor(GitHubUserDTO dto, Long serverId) {
        return gitHubUserProcessor.findOrCreateAuthor(dto, serverId);
    }

    /** Whether the person is erased: an item refresh assigns them to nothing and asks them for no review (#6188). */
    protected boolean erased(GitHubUserDTO dto, Long serverId) {
        return gitHubUserProcessor.erased(serverId, dto.getDatabaseId());
    }

    /**
     * Find an existing label or create a new one from the DTO.
     * <p>
     * CRITICAL: Always looks up by repository + name FIRST because this is the unique
     * constraint (uq_label_repository_name). This handles the case where GraphQL sync
     * created a label with a deterministic ID, then a webhook arrives with the actual
     * GitHub databaseId. Looking up by the webhook's ID would miss the existing entity.
     * <p>
     * Uses atomic insertIfAbsent to prevent race conditions when concurrent threads
     * try to create the same label simultaneously.
     * <p>
     * NEVER changes the ID of an existing (managed) entity - Hibernate will throw
     * "identifier of an instance was altered" exception.
     */
    @Nullable
    protected Label findOrCreateLabel(GitHubLabelDTO dto, Repository repository) {
        if (dto == null || dto.name() == null || dto.name().isBlank()) {
            return null;
        }
        LabelRepository labels = Objects.requireNonNull(labelRepository);

        // ALWAYS check by unique key (repository_id + name) FIRST - this is the constraint we enforce.
        Optional<Label> existingOpt = labels.findByRepositoryIdAndName(repository.getId(), dto.name());

        // Fall back to nativeId lookup if name lookup didn't find it (handles label renames)
        if (existingOpt.isEmpty() && dto.id() != null) {
            Long serverId = repository.getServerId();
            existingOpt = labels.findByNativeIdAndServerId(dto.id(), serverId);
        }

        if (existingOpt.isPresent()) {
            return existingOpt.get();
        }

        // Use atomic insert to prevent race conditions.
        // If another thread inserted first, this returns 0 and we fetch the winner.
        Long serverId = repository.getServerId();
        labels.insertIfAbsent(dto.id(), serverId, dto.name(), dto.color(), repository.getId());

        // Always fetch by business key — the PK is auto-generated and unknown here.
        return labels.findByRepositoryIdAndName(repository.getId(), dto.name()).orElse(null);
    }

    /**
     * Find an existing milestone or create a new one from the DTO.
     * <p>
     * CRITICAL: Always looks up by repository + number FIRST because this is the unique
     * constraint (uk_milestone_number_repository). This handles the case where GraphQL sync
     * created a milestone with a deterministic ID, then a webhook arrives with the actual
     * GitHub databaseId. Looking up by the webhook's ID would miss the existing entity.
     * <p>
     * Uses atomic insertIfAbsent to prevent race conditions when concurrent threads
     * try to create the same milestone simultaneously.
     * <p>
     * For GraphQL responses that don't include databaseId (id is null), we generate a
     * deterministic negative ID to avoid collision with real GitHub IDs.
     * <p>
     * NEVER changes the ID of an existing (managed) entity - Hibernate will throw
     * "identifier of an instance was altered" exception.
     */
    @Nullable
    protected Milestone findOrCreateMilestone(GitHubMilestoneDTO dto, Repository repository) {
        if (dto == null || dto.number() <= 0) {
            return null;
        }
        MilestoneRepository milestones = Objects.requireNonNull(milestoneRepository);

        // ALWAYS check by unique key (repository_id + number) FIRST - this is the constraint we enforce.
        Optional<Milestone> existingOpt = milestones.findByNumberAndRepositoryId(dto.number(), repository.getId());

        if (existingOpt.isPresent()) {
            return existingOpt.get();
        }

        // Use atomic insert to prevent race conditions.
        // If another thread inserted first, this returns 0 and we fetch the winner.
        String title = dto.title() != null ? dto.title() : "Milestone " + dto.number();
        String htmlUrl = dto.htmlUrl() != null ? dto.htmlUrl() : "";
        String state =
                parseMilestoneState(dto.state() == null ? "open" : dto.state()).name();

        Long serverId = repository.getServerId();
        int inserted = milestones.insertIfAbsent(
                dto.id(),
                serverId,
                dto.number(),
                title,
                dto.description(),
                state,
                htmlUrl,
                dto.dueOn(),
                repository.getId(),
                dto.createdAt(),
                dto.updatedAt(),
                Instant.now());

        if (inserted == 0) {
            // Another thread inserted first - fetch the winner
            return milestones
                    .findByNumberAndRepositoryId(dto.number(), repository.getId())
                    .orElse(null);
        }

        // We inserted - fetch the entity to return a managed instance.
        // Must look up by natural key (number + repository), not by milestoneId,
        // because the table uses auto-generated synthetic PKs (the milestoneId here
        // is the native provider ID stored in native_id, not the synthetic PK).
        return milestones
                .findByNumberAndRepositoryId(dto.number(), repository.getId())
                .orElse(null);
    }

    /**
     * Converts a GitHub API milestone state string to Milestone.State enum.
     */
    private Milestone.State parseMilestoneState(String state) {
        if (state == null) {
            log.warn("Milestone state is null, defaulting to OPEN. "
                    + "This may indicate missing data in webhook or GraphQL response.");
            return Milestone.State.OPEN;
        }
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "OPEN" -> Milestone.State.OPEN;
            case "CLOSED" -> Milestone.State.CLOSED;
            default -> {
                log.warn("Unknown milestone state '{}', defaulting to OPEN", state);
                yield Milestone.State.OPEN;
            }
        };
    }

    /**
     * Sanitize string for PostgreSQL storage (removes null characters).
     * Delegates to {@link PostgresStringUtils#sanitize(String)}.
     */
    @Nullable
    protected String sanitize(@Nullable String input) {
        return PostgresStringUtils.sanitize(input);
    }

    // Shared relationship update helpers (used by Issue and PR processors)

    /**
     * Updates assignees collection from DTO list.
     * Shared between Issue and PullRequest processors to avoid code duplication.
     *
     * @param assigneeDtos the assignee DTOs from GitHub (null means don't update)
     * @param currentAssignees the current assignee set to update (modified in place)
     * @return true if assignments changed, false otherwise
     */
    protected boolean updateAssignees(
            @Nullable List<GitHubUserDTO> assigneeDtos, Set<ProviderUser> currentAssignees, Long serverId) {
        if (assigneeDtos == null) {
            return false;
        }

        Set<ProviderUser> newAssignees = new HashSet<>();
        for (GitHubUserDTO assigneeDto : assigneeDtos) {
            // A null entry names nobody; an erased person is assigned to nothing again (#6188).
            if (assigneeDto == null || erased(assigneeDto, serverId)) continue;
            ProviderUser assignee = findOrCreateUser(assigneeDto, serverId);
            if (assignee != null) {
                newAssignees.add(assignee);
            }
        }

        if (!currentAssignees.equals(newAssignees)) {
            currentAssignees.clear();
            currentAssignees.addAll(newAssignees);
            return true;
        }
        return false;
    }

    /**
     * Updates labels collection from DTO list.
     * Shared between Issue and PullRequest processors to avoid code duplication.
     *
     * @param labelDtos the label DTOs from GitHub (null means don't update)
     * @param currentLabels the current label collection to update (modified in place)
     * @param repository the repository context for label lookup/creation
     * @return true if labels changed, false otherwise
     */
    protected boolean updateLabels(
            @Nullable List<GitHubLabelDTO> labelDtos, Collection<Label> currentLabels, Repository repository) {
        if (labelDtos == null) {
            return false;
        }

        Set<Label> newLabels = new HashSet<>();
        for (GitHubLabelDTO labelDto : labelDtos) {
            Label label = findOrCreateLabel(labelDto, repository);
            if (label != null) {
                newLabels.add(label);
            }
        }

        if (!new HashSet<>(currentLabels).equals(newLabels)) {
            currentLabels.clear();
            currentLabels.addAll(newLabels);
            return true;
        }
        return false;
    }

    /**
     * Replaces the pull request's requested reviewers with GitHub's list. GitHub lists only the reviewers it
     * is waiting for, so a listed reviewer carries no review state. A bot asked to review is left out, as the
     * sync leaves it out, so the two never disagree about the row.
     *
     * @param reviewerDtos the reviewer DTOs from GitHub (null means don't update)
     * @return true if reviewers changed, false otherwise
     */
    protected boolean updateRequestedReviewers(
            @Nullable List<GitHubUserDTO> reviewerDtos, PullRequest pullRequest, Long serverId, Instant observedAt) {
        if (reviewerDtos == null) {
            return false;
        }
        Set<ProviderUser> reviewers = new HashSet<>();
        for (GitHubUserDTO reviewerDto : reviewerDtos) {
            if (reviewerDto == null || reviewerDto.type() == ProviderUser.Type.BOT || erased(reviewerDto, serverId)) {
                continue;
            }
            ProviderUser reviewer = findOrCreateUser(reviewerDto, serverId);
            if (reviewer != null) {
                reviewers.add(reviewer);
            }
        }
        return pullRequest.replaceRequestedReviewers(reviewers, observedAt);
    }
}
