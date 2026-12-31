package de.tum.cit.aet.hephaestus.work.integrations.github.milestone;

import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitHub milestones.
 * <p>
 * This service handles the conversion of GitHubMilestoneDTO to Milestone entities,
 * persists them, and publishes appropriate domain events.
 * <p>
 * <b>Note on Milestone IDs:</b>
 * GitHub's GraphQL API does not expose databaseId for milestones, while webhooks do.
 * To avoid duplicates, this processor always uses number-based lookup within a repository
 * (milestone numbers are unique per repository). When the real GitHub databaseId is available
 * from webhooks, it updates the entity ID accordingly.
 */
@Service
public class GitHubMilestoneProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitHubMilestoneProcessor.class);

    private final MilestoneRepository milestoneRepository;
    private final GitHubUserProcessor gitHubUserProcessor;
    private final ApplicationEventPublisher eventPublisher;

    public GitHubMilestoneProcessor(
            MilestoneRepository milestoneRepository,
            GitHubUserProcessor gitHubUserProcessor,
            ApplicationEventPublisher eventPublisher) {
        this.milestoneRepository = milestoneRepository;
        this.gitHubUserProcessor = gitHubUserProcessor;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Process a GitHub milestone DTO and persist it as a Milestone entity.
     * <p>
     * <b>IMPORTANT:</b> Always uses number-based lookup within the repository to find existing milestones.
     * This ensures that milestones created via webhooks (with real GitHub databaseId) and milestones
     * synced via GraphQL (which doesn't provide databaseId) are treated as the same entity.
     * <p>
     * When the real GitHub databaseId is available (from webhooks), it will be used as the entity ID
     * and will replace any previously generated deterministic ID.
     *
     * @param dto the GitHub milestone DTO
     * @param repository the repository this milestone belongs to
     * @param creatorDto optional creator user DTO
     * @param context processing context with scope information
     * @return the persisted Milestone entity
     */
    @Transactional
    public @Nullable Milestone process(
            @Nullable GitHubMilestoneDTO dto,
            Repository repository,
            @Nullable GitHubUserDTO creatorDto,
            ProcessingContext context) {
        if (dto == null) {
            log.warn(
                    "Skipped milestone processing: reason=nullDto, repoId={}",
                    repository != null ? repository.getId() : null);
            return null;
        }

        if (dto.number() <= 0) {
            log.warn("Skipped milestone processing: reason=invalidNumber, repoId={}", repository.getId());
            return null;
        }

        // Always look up by number within the repository to avoid duplicates.
        // The milestone number is unique within a repository and is the canonical identifier.
        // The row lock makes the compare with the stored updated_at and the write after it one step.
        milestoneRepository.lockByRepositoryIdAndNumber(repository.getId(), dto.number());
        Optional<Milestone> existingOpt =
                milestoneRepository.findByNumberAndRepositoryId(dto.number(), repository.getId());
        boolean isNew = existingOpt.isEmpty();

        Milestone milestone = existingOpt.orElseGet(Milestone::new);

        // GraphQL gives no database id for a milestone. Only a webhook supplies it.
        if (dto.id() != null) {
            milestone.setNativeId(dto.id());
        }

        Instant incomingUpdatedAt = ProviderStateVersion.atStoredPrecision(dto.updatedAt());
        // A late delivery would restore an older title, state or due date (sync-lifecycle.mdx).
        // A sync read that began after the last write may settle an equal version, because issue counts change
        // without moving updated_at. Identity is not versioned: a refused webhook still records the real id above,
        // which a later delete looks up.
        if (!isNew
                && ProviderStateVersion.refuses(
                        incomingUpdatedAt,
                        milestone.getUpdatedAt(),
                        context.isSync(),
                        context.observedAt(),
                        milestone.getLastSyncAt())) {
            log.debug(
                    "Skipped stale milestone update: milestoneId={}, existingUpdatedAt={}, dtoUpdatedAt={}",
                    milestone.getId(),
                    milestone.getUpdatedAt(),
                    incomingUpdatedAt);
            return milestone;
        }

        // Set provider for new milestones
        if (isNew) {
            milestone.setProviderId(Objects.requireNonNull(context.providerId()));
        }
        if (dto.number() > 0) {
            milestone.setNumber(dto.number());
        }
        if (dto.title() != null) {
            milestone.setTitle(dto.title());
        }
        if (isNew || dto.description() != null) {
            milestone.setDescription(dto.description());
        }
        if (dto.htmlUrl() != null) {
            milestone.setHtmlUrl(dto.htmlUrl());
        }
        if (isNew || dto.dueOn() != null) {
            milestone.setDueOn(dto.dueOn());
        }
        if (dto.state() != null) {
            milestone.setState(parseState(dto.state()));
        } else if (isNew) {
            // Default to OPEN for new milestones without state
            milestone.setState(Milestone.State.OPEN);
        }
        // Set timestamps if provided
        if (dto.createdAt() != null) {
            milestone.setCreatedAt(dto.createdAt());
        }
        if (incomingUpdatedAt != null) {
            milestone.setUpdatedAt(incomingUpdatedAt);
        }
        if (dto.closedAt() != null) {
            milestone.setClosedAt(dto.closedAt());
        }
        milestone.setRepository(repository);

        // Set creator if provided
        if (creatorDto != null) {
            User creator = findOrCreateCreator(creatorDto, Objects.requireNonNull(context.providerId()));
            milestone.setCreator(creator);
        }

        // Mark sync timestamp
        milestone.setLastSyncAt(Instant.now());

        Milestone saved = milestoneRepository.save(milestone);

        // Publish domain event with ScmEventPayload DTO
        ScmEventPayload.MilestoneData milestoneData = GitHubPayloads.milestoneData(saved);
        EventContext eventContext = context.event();
        if (isNew) {
            eventPublisher.publishEvent(new ScmDomainEvent.MilestoneCreated(milestoneData, eventContext));
            log.debug("Created milestone: milestoneId={}, milestoneNumber={}", saved.getId(), saved.getNumber());
        } else {
            eventPublisher.publishEvent(new ScmDomainEvent.MilestoneUpdated(milestoneData, eventContext));
            log.debug("Updated milestone: milestoneId={}, milestoneNumber={}", saved.getId(), saved.getNumber());
        }

        return saved;
    }

    /**
     * Deletes a milestone. The number in its repository finds it: GitHub's lists give no database id for a milestone,
     * so a stored milestone can be without one.
     */
    @Transactional
    public void delete(long repositoryId, int number, ProcessingContext context) {
        milestoneRepository.findByNumberAndRepositoryId(number, repositoryId).ifPresent(milestone -> {
            Long milestoneId = milestone.getId();
            String title = milestone.getTitle();
            milestoneRepository.takeOffWork(milestoneId);
            milestoneRepository.deleteById(milestoneId);
            eventPublisher.publishEvent(new ScmDomainEvent.MilestoneDeleted(milestoneId, title, context.event()));
            log.info("Deleted milestone: milestoneId={}, milestoneNumber={}", milestoneId, number);
        });
    }

    /**
     * Converts a GitHub API milestone state string to Milestone.State enum.
     */
    private Milestone.State parseState(String state) {
        if (state == null) {
            log.warn(
                    "Milestone state is null, defaulting to OPEN. This may indicate missing data in webhook or GraphQL response.");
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

    @Nullable
    private User findOrCreateCreator(GitHubUserDTO dto, Long providerId) {
        return gitHubUserProcessor.findOrCreateAuthor(dto, providerId);
    }
}
