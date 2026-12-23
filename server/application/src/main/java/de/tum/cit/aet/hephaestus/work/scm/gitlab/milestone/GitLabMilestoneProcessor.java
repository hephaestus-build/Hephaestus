package de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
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
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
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
 * a deterministic negative nativeId based on (repositoryId, iid).
 */
@Service
public class GitLabMilestoneProcessor extends BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabMilestoneProcessor.class);

    private final GitLabInstance gitLabInstance;
    private final MilestoneRepository milestoneRepository;
    private final IssueRepository issueRepository;
    private final ApplicationEventPublisher eventPublisher;

    public GitLabMilestoneProcessor(
            GitLabUserService gitLabUserService,
            UserRepository userRepository,
            LabelRepository labelRepository,
            GitLabInstance gitLabInstance,
            MilestoneRepository milestoneRepository,
            IssueRepository issueRepository,
            ApplicationEventPublisher eventPublisher) {
        super(gitLabUserService, userRepository, labelRepository);
        this.gitLabInstance = gitLabInstance;
        this.milestoneRepository = milestoneRepository;
        this.issueRepository = issueRepository;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Processes a GitLab milestone DTO and persists it as a Milestone entity.
     * <p>
     * Lookup is always by (iid, repository_id) — the canonical unique key.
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

        // The row lock makes the compare with the stored updated_at and the write after it one step.
        milestoneRepository.lockByRepositoryIdAndNumber(repository.getId(), dto.iid());
        Optional<Milestone> existingOpt =
                milestoneRepository.findByNumberAndRepositoryId(dto.iid(), repository.getId());
        boolean isNew = existingOpt.isEmpty();

        Milestone milestone = existingOpt.orElseGet(Milestone::new);

        if (isNew) {
            milestone.setNativeId(nativeIdOf(dto, repository));
            milestone.setProviderId(Objects.requireNonNull(context.providerId()));
        } else if (!dto.groupMilestone() && milestone.getNativeId() < 0) {
            // Existing milestone was stored with deterministic ID but now has real ID
            milestone.setNativeId(dto.nativeId());
        }

        // A late webhook would restore an older title, state or due date (sync-lifecycle.mdx).
        Instant incomingUpdatedAt = ProviderStateVersion.atStoredPrecision(parseGitLabTimestamp(dto.updatedAt()));
        // A sync read that began after the last write may settle an equal version, because issue counts change
        // without moving updated_at. Identity is not versioned: a refused webhook still records the real id above.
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

        milestone.setNumber(dto.iid());

        if (dto.title() != null) {
            milestone.setTitle(Objects.requireNonNullElse(sanitize(dto.title()), ""));
        }
        if (isNew || dto.description() != null) {
            milestone.setDescription(sanitize(dto.description()));
        }

        // Construct htmlUrl
        String htmlUrl = buildHtmlUrl(dto, repository);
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
        } else if (isNew) {
            milestone.setState(Milestone.State.OPEN);
        }

        // Due date parsing
        if (dto.dueDate() != null) {
            milestone.setDueOn(parseDateToInstant(dto.dueDate()));
        } else if (isNew) {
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
        Optional<Milestone> stored = milestoneRepository.findByNumberAndRepositoryId(dto.iid(), repository.getId());
        if (stored.isPresent()) {
            return stored.get();
        }
        // A webhook can store it at the same time; then its row stays.
        milestoneRepository.insertIfAbsent(
                nativeIdOf(dto, repository),
                repository.getProviderId(),
                dto.iid(),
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
                .findByNumberAndRepositoryId(dto.iid(), repository.getId())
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
        return dto.groupMilestone() ? generateDeterministicMilestoneId(repository.getId(), dto.iid()) : dto.nativeId();
    }

    /**
     * Generates a deterministic negative nativeId for group milestones.
     * <p>
     * Group milestones share a single global ID across all projects in the group.
     * Using the real global ID would cause {@code (provider_id, native_id)} constraint
     * violations when the same group milestone is stored for multiple projects.
     */
    private static long generateDeterministicMilestoneId(long repositoryId, int iid) {
        long combined = (repositoryId << 32) | (iid & 0xFFFFFFFFL);
        return -combined;
    }

    @Nullable
    private String buildHtmlUrl(GitLabMilestoneDTO dto, Repository repository) {
        if (dto.webPath() != null && !dto.webPath().isBlank()) {
            // GraphQL path: serverUrl + webPath
            return gitLabInstance.defaultServerUrl() + dto.webPath();
        }
        if (dto.projectWebUrl() != null && !dto.projectWebUrl().isBlank()) {
            // Webhook path: project.web_url + "/-/milestones/" + iid
            return dto.projectWebUrl() + "/-/milestones/" + dto.iid();
        }
        // Fallback: construct from repository nameWithOwner
        if (repository.getNameWithOwner() != null) {
            return (gitLabInstance.defaultServerUrl()
                    + "/"
                    + repository.getNameWithOwner()
                    + "/-/milestones/"
                    + dto.iid());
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
