package de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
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
 * Processor for GitLab milestones.
 * <p>
 * Converts {@link GitLabMilestoneDTO} to {@link Milestone} entities, persists them,
 * and publishes domain events. Extends {@link BaseGitLabProcessor} for shared
 * utilities (timestamp parsing, sanitization).
 * <p>
 * <b>State mapping:</b>
 * <ul>
 *   <li>GitLab {@code "active"} &rarr; {@link Milestone.State#OPEN}</li>
 *   <li>GitLab {@code "closed"} &rarr; {@link Milestone.State#CLOSED}</li>
 * </ul>
 * <p>
 * <b>Group milestone handling:</b>
 * Group milestones share a single global ID across all projects. To avoid
 * {@code (provider_id, native_id)} constraint violations, group milestones use
 * a deterministic negative nativeId based on the repository and their GitLab id.
 */
@Service
public class GitLabMilestoneProcessor extends BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabMilestoneProcessor.class);

    private final IdentityProviderLookup identityProviders;
    private final MilestoneRepository milestoneRepository;
    private final IssueRepository issueRepository;
    private final ApplicationEventPublisher eventPublisher;

    public GitLabMilestoneProcessor(
            GitLabUserService gitLabUserService,
            UserRepository userRepository,
            LabelRepository labelRepository,
            IdentityProviderLookup identityProviders,
            MilestoneRepository milestoneRepository,
            IssueRepository issueRepository,
            ApplicationEventPublisher eventPublisher) {
        super(gitLabUserService, userRepository, labelRepository);
        this.identityProviders = identityProviders;
        this.milestoneRepository = milestoneRepository;
        this.issueRepository = issueRepository;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Processes a GitLab milestone DTO and persists it as a Milestone entity.
     * <p>
     * Lookup is by (number, repository_id), with the number of {@link GitLabMilestoneDTO#storedNumber}: a project and
     * its groups each count their milestones from 1, so the {@code iid} alone can name more than one.
     *
     * @param dto        the GitLab milestone DTO
     * @param repository the repository this milestone belongs to
     * @param context    processing context with scope information
     * @return the persisted Milestone entity, or null if the DTO is invalid
     */
    @Transactional
    @Nullable
    public Milestone process(@Nullable GitLabMilestoneDTO dto, Repository repository, ProcessingContext context) {
        if (dto == null) {
            log.warn(
                    "Skipped milestone processing: reason=nullDto, repoId={}",
                    repository != null ? repository.getId() : null);
            return null;
        }

        if (dto.iid() <= 0) {
            log.warn("Skipped milestone processing: reason=invalidIid, repoId={}", repository.getId());
            return null;
        }

        int number = dto.storedNumber();
        String htmlUrl = buildHtmlUrl(dto, repository);
        // The row lock makes the compare with the stored updated_at and the write after it one step.
        milestoneRepository.lockByRepositoryIdAndNumber(repository.getId(), number);
        Optional<Milestone> existingOpt = milestoneRepository.findByNumberAndRepositoryId(number, repository.getId());
        boolean isNew = existingOpt.isEmpty();

        Milestone milestone = existingOpt.orElseGet(Milestone::new);

        // Another milestone holds the number: one that GitLab deleted before it gave the number again, or one of a
        // group or of another project that an earlier version stored here. That version could leave this milestone's id
        // on the other's content, so a sync compares the address too. Nothing of the other may stay, and its version
        // says nothing about this one. A webhook does not compare it: a late one can carry the address from before a
        // rename.
        boolean replaces = !isNew
                && !dto.groupMilestone()
                && ((context.isSync() && !Objects.equals(milestone.getHtmlUrl(), htmlUrl))
                        || (milestone.getNativeId() > 0 && milestone.getNativeId() != dto.nativeId()));
        boolean fresh = isNew || replaces;
        if (replaces) {
            milestone.setClosedAt(null);
            milestone.setState(Milestone.State.OPEN);
        }

        milestone.setNativeId(nativeIdOf(dto, repository));
        milestone.setNumber(number);
        if (isNew) {
            milestone.setProviderId(Objects.requireNonNull(context.providerId()));
        }

        // A late webhook would restore an older title, state or due date (sync-lifecycle.mdx).
        Instant incomingUpdatedAt = ProviderStateVersion.atStoredPrecision(parseGitLabTimestamp(dto.updatedAt()));
        // A sync read that began after the last write may settle an equal version, because issue counts change
        // without moving updated_at. Identity is not versioned: a refused write still records the real id above.
        if (!fresh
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

        if (dto.title() != null) {
            milestone.setTitle(Objects.requireNonNullElse(sanitize(dto.title()), ""));
        }
        if (fresh || dto.description() != null) {
            milestone.setDescription(sanitize(dto.description()));
        }

        if (htmlUrl != null) {
            milestone.setHtmlUrl(htmlUrl);
        } else if (isNew) {
            milestone.setHtmlUrl(""); // @NonNull field
        }

        // State mapping
        if (dto.state() != null) {
            Milestone.State newState = parseState(dto.state());
            Milestone.State oldState = milestone.getState();
            milestone.setState(newState);

            // Approximate closedAt: set on close, clear on reopen. A row from the answer for an item has none yet.
            if (newState == Milestone.State.CLOSED
                    && (oldState != Milestone.State.CLOSED || milestone.getClosedAt() == null)) {
                Instant updatedAt = parseGitLabTimestamp(dto.updatedAt());
                milestone.setClosedAt(updatedAt != null ? updatedAt : Instant.now());
            } else if (newState == Milestone.State.OPEN && oldState == Milestone.State.CLOSED) {
                milestone.setClosedAt(null);
            }
        } else if (fresh) {
            milestone.setState(Milestone.State.OPEN);
        }

        // Due date parsing
        if (dto.dueDate() != null) {
            milestone.setDueOn(parseDateToInstant(dto.dueDate()));
        } else if (fresh) {
            milestone.setDueOn(null);
        }

        // Issue counts (only from GraphQL, not webhooks)
        if (dto.totalIssuesCount() != null && dto.closedIssuesCount() != null) {
            milestone.setOpenIssuesCount(dto.totalIssuesCount() - dto.closedIssuesCount());
            milestone.setClosedIssuesCount(dto.closedIssuesCount());
        }

        // Timestamps
        if (dto.createdAt() != null) {
            milestone.setCreatedAt(parseGitLabTimestamp(dto.createdAt()));
        }
        if (incomingUpdatedAt != null) {
            milestone.setUpdatedAt(incomingUpdatedAt);
        }

        milestone.setRepository(repository);
        milestone.setLastSyncAt(Instant.now());

        Milestone saved = milestoneRepository.save(milestone);

        ScmEventPayload.MilestoneData milestoneData = ScmEventPayload.MilestoneData.from(saved);
        EventContext eventContext = EventContext.from(context);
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
     * The milestone that the answer for an issue or a merge request names. One that is not stored yet is stored from
     * that answer, because the item is not read again before it changes. The next listing of the milestones completes
     * it: the row has no version yet, so each version replaces it.
     */
    @Transactional
    @Nullable
    public Milestone findOrCreate(@Nullable GitLabMilestoneDTO dto, Repository repository) {
        if (dto == null || dto.iid() <= 0) {
            return null;
        }
        Optional<Milestone> stored =
                milestoneRepository.findByNumberAndRepositoryId(dto.storedNumber(), repository.getId());
        if (stored.isPresent()) {
            return stored.get();
        }
        // A webhook can store it at the same time; then its row stays.
        milestoneRepository.insertIfAbsent(
                nativeIdOf(dto, repository),
                repository.getProviderId(),
                dto.storedNumber(),
                Objects.requireNonNullElse(sanitize(dto.title()), ""),
                null,
                parseState(Objects.requireNonNullElse(dto.state(), "active")).name(),
                Objects.requireNonNullElse(buildHtmlUrl(dto, repository), ""),
                null,
                0,
                0,
                repository.getId(),
                null,
                null,
                Instant.now());
        return milestoneRepository
                .findByNumberAndRepositoryId(dto.storedNumber(), repository.getId())
                .orElse(null);
    }

    /**
     * The id of the repository's row of the milestone with this GitLab id, or null when none is stored. A webhook for an issue or a merge request names only the
     * id, not whether a project or a group owns the milestone.
     */
    @Transactional(readOnly = true)
    public @Nullable Long storedId(@Nullable Long gitLabId, Repository repository) {
        if (gitLabId == null) return null;
        return milestoneRepository
                .findByNativeIdAndProviderId(gitLabId, repository.getProviderId())
                .filter(milestone -> milestone.getRepository().getId().equals(repository.getId()))
                .or(() -> milestoneRepository.findByNumberAndRepositoryId(
                        GitLabMilestoneDTO.groupNumber(gitLabId), repository.getId()))
                .map(Milestone::getId)
                .orElse(null);
    }

    /**
     * Deletes a milestone by its number and repository, cleaning up issue references first.
     *
     * @param milestoneId the milestone database PK
     * @param context     processing context with scope information
     */
    @Transactional
    public void delete(@Nullable Long milestoneId, ProcessingContext context) {
        if (milestoneId == null) {
            return;
        }

        milestoneRepository.findById(milestoneId).ifPresent(milestone -> {
            int clearedCount = issueRepository.clearMilestoneReferences(milestoneId);
            if (clearedCount > 0) {
                log.debug("Cleared milestone references from {} issues before deletion", clearedCount);
            }

            milestoneRepository.delete(milestone);
            eventPublisher.publishEvent(
                    new ScmDomainEvent.MilestoneDeleted(milestoneId, milestone.getTitle(), EventContext.from(context)));
            log.info("Deleted milestone: milestoneId={}, milestoneNumber={}", milestoneId, milestone.getNumber());
        });
    }

    /**
     * Maps GitLab milestone state to the Milestone.State enum.
     * <p>
     * GitLab uses {@code "active"}/{@code "closed"} (different from GitHub's {@code "open"}/{@code "closed"}).
     */
    static Milestone.State parseState(String state) {
        if (state == null) {
            return Milestone.State.OPEN;
        }
        return switch (state.toLowerCase(Locale.ROOT)) {
            case "active" -> Milestone.State.OPEN;
            case "closed" -> Milestone.State.CLOSED;
            default -> {
                log.warn("Unknown GitLab milestone state '{}', defaulting to OPEN", state);
                yield Milestone.State.OPEN;
            }
        };
    }

    /** Group milestone ids must not collide with project milestone ids on the same provider. */
    private static long nativeIdOf(GitLabMilestoneDTO dto, Repository repository) {
        return dto.groupMilestone() ? deterministicNativeId(repository.getId(), dto.storedNumber()) : dto.nativeId();
    }

    /**
     * The negative nativeId of a group milestone in one repository.
     * <p>
     * Group milestones share a single global ID across all projects in the group.
     * Using the real global ID would cause {@code (provider_id, native_id)} constraint
     * violations when the same group milestone is stored for multiple projects.
     */
    private static long deterministicNativeId(long repositoryId, int number) {
        return -((repositoryId << 32) | (number & 0xFFFFFFFFL));
    }

    private String serverUrlOf(Repository repository) {
        return GitLabCalls.serverUrlOf(identityProviders
                .findById(Objects.requireNonNull(repository.getProviderId()))
                .orElseThrow()
                .serverUrl());
    }

    @Nullable
    private String buildHtmlUrl(GitLabMilestoneDTO dto, Repository repository) {
        if (dto.webPath() != null && !dto.webPath().isBlank()) {
            // GraphQL path: serverUrl + webPath
            return serverUrlOf(repository) + dto.webPath();
        }
        if (dto.projectWebUrl() != null && !dto.projectWebUrl().isBlank()) {
            // Webhook path: project.web_url + "/-/milestones/" + iid
            return dto.projectWebUrl() + "/-/milestones/" + dto.iid();
        }
        // Fallback: construct from repository nameWithOwner
        if (repository.getNameWithOwner() != null) {
            return (serverUrlOf(repository) + "/" + repository.getNameWithOwner() + "/-/milestones/" + dto.iid());
        }
        return null;
    }

    /**
     * Parses a date string to an Instant at midnight UTC.
     * <p>
     * Handles both date-only strings ({@code "2026-06-01"}) and full ISO-8601
     * timestamps ({@code "2026-06-01T00:00:00Z"}) for resilience against
     * GitLab API format changes.
     */
    @Nullable
    static Instant parseDateToInstant(@Nullable String dateStr) {
        if (dateStr == null || dateStr.isBlank()) {
            return null;
        }
        // Try date-only format first (GitLab's current format for dueDate)
        try {
            return LocalDate.parse(dateStr).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException e) {
            // Fall back to full timestamp parsing
            try {
                return Instant.parse(dateStr);
            } catch (DateTimeParseException e2) {
                // The GitLab server writes this value with no length bound. A cut copy could split a credential so
                // that the log mask misses it, so the record gives the length only.
                log.warn("Could not parse milestone due date: length={}", dateStr.length());
                return null;
            }
        }
    }
}
