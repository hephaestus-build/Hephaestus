package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabDeletedIssues;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.metrics.GitLabMetrics;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.ListedItemChanges;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.ListedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredItem;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Deletion reconciliation for GitLab issues and merge requests — the half of "sync" that upserts
 * cannot do. The GitLab counterpart of {@code GitHubDeletionSweepService}, reusing the same shared,
 * integration-agnostic tombstone infrastructure ({@code Issue#deletedAt},
 * {@code IssueRepository#tombstone{Issues,PullRequests}ByRepositoryIdAndNumbers}).
 *
 * <p>Every GitLab sync path is upsert-only, so an issue or merge request removed upstream survives
 * locally forever. It is worse than for GitHub: GitLab emits <em>no issue- or merge-request-deletion
 * webhook at all</em>, so there is not even a missed event to blame — a deleted issue or MR simply has
 * no code path that would ever notice it, and its phantom row permanently inflates the per-project
 * counts the admin UI reports and keeps feeding practice-review and conversation context as if it were
 * live. This sweep is the only mechanism that closes the gap.
 *
 * <p>The method is a set difference. For each project it enumerates the complete upstream IID set with
 * a number-only GraphQL query ({@code GetProjectIssueNumbers} / {@code GetProjectMergeRequestNumbers},
 * a fraction of the complexity of the content queries), diffs it against the live local numbers
 * (GitLab stores each issue/MR under the repository keyed by its per-project {@code iid}, which is the
 * {@code Issue.number} the mirror persists), and tombstones the remainder. It follows the
 * {@code removeStale*} precedent already established for repositories, labels and milestones rather
 * than inventing a second shape for the same idea.
 *
 * <h2>Fail-closed</h2>
 *
 * A sweep that deletes on bad data is far worse than the phantom row it exists to remove, because the
 * phantom is visible and self-correcting and a wrong deletion is not. So deletion is authorized by
 * <em>provable completeness</em> and nothing else: {@link UpstreamListing#complete()} is true only
 * when pagination ran to {@code hasNextPage == false} with no rate-limit abort, no GraphQL error, no
 * thrown exception, no unparseable IID, no page-cap truncation, no
 * cancellation, a {@code count} that was actually observed, and an IID count that agrees exactly with
 * that {@code count}. Any doubt — including a doubt this code did not anticipate, since the flag
 * starts {@code false} and is set only on the one clean exit — skips the entity class entirely and
 * deletes nothing. A partial listing is never merged with a previous one.
 *
 * <h3>An empty listing is not evidence of an empty project</h3>
 *
 * The completeness proof above is a proof about <em>pagination</em>, and pagination is trivially
 * "complete" for a listing that returned nothing: {@code 0 == 0} satisfies the count cross-check
 * exactly as well as {@code 4000 == 4000} does. That is the one shape where the strongest check in
 * this class has no discriminating power at all, and it authorizes tombstoning the entire project.
 * Two further guards close it, both fail-closed:
 *
 * <ol>
 *   <li><b>{@code featureDisabled}</b> — GitLab's {@code IssuesFinder} silently scopes out projects
 *       whose Issues feature is switched off ({@code .merge(Project.with_issues_enabled)}), and the
 *       merge-request finder behaves the same way. Turning the feature off therefore does not raise an
 *       error; it renders as a perfectly well-formed, perfectly "complete" listing of zero items.
 *       The sweep now selects {@code project.issuesEnabled} / {@code project.mergeRequestsEnabled}
 *       alongside the connection and refuses the listing whenever the relevant flag is explicitly
 *       {@code false}. A toggled-off feature hides upstream data; it does not delete it.
 *   <li><b>{@code emptyUpstreamWithLiveMirror}</b> — independently of any flag, a provably-complete but
 *       <em>empty</em> upstream listing is refused whenever the mirror still holds live rows of that
 *       class. The two readings of that combination are "every issue in the project was deleted since
 *       the last sync" and "something about this listing is wrong (permission scope-out, a feature flag
 *       GitLab has not told us about, a vendor bug)". The first is rare. To be wrong
 *       about the second costs the whole project. So the sweep declines and
 *       reports degraded rather than deleting on the least trustworthy evidence it can receive.
 * </ol>
 *
 * <p>Both guards only stop the inference from the listing. {@code DeletedIssues} first asks for missing issues and merge
 * requests themselves, also after an empty listing. It asks for a limited number in one pass.
 *
 * <p>Only an item of which GitLab itself says that it does not exist is erased ({@link GitLabDeletedIssues}). For all
 * else it is a tombstone rather than row deletion: see {@code Issue#deletedAt}.
 * {@code IssueRepository.upsertCore} / {@code PullRequestRepository.upsertCore} clear the tombstone
 * ({@code deleted_at = NULL}) when a sync writes the item again. An incremental sync reads only changed items, so the
 * sweep itself also shows a hidden item again when a complete listing names its ID. A confidential issue stays hidden.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabDeletionSweepService {

    private final GitLabProjectAdmission admission;

    private static final Logger log = LoggerFactory.getLogger(GitLabDeletionSweepService.class);

    private static final String ISSUE_QUERY_DOCUMENT = "GetProjectIssueNumbers";
    private static final String MERGE_REQUEST_QUERY_DOCUMENT = "GetProjectMergeRequestNumbers";

    /** The connection maximum. A number-only page is cheap, so the largest legal page minimises round trips. */
    private static final int SWEEP_PAGE_SIZE = GitLabSyncConstants.DEFAULT_PAGE_SIZE;

    private final SyncTargetProvider syncTargetProvider;
    private final GitLabNoteReconciliationService noteReconciliation;
    private final Counter unverifiedNoteParents;
    private final Counter skippedSweeps;
    private final IssueRepository issueRepository;
    private final GitLabDeletedIssues deletedIssues;
    private final RepositoryRepository repositoryRepository;
    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabSyncProperties gitLabProperties;
    private final RepositorySources repositorySources;
    private final GitLabOrganizationLinkService organizationLinkService;

    public GitLabDeletionSweepService(
            IssueRepository issueRepository,
            GitLabDeletedIssues deletedIssues,
            RepositoryRepository repositoryRepository,
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabSyncProperties gitLabProperties,
            RepositorySources repositorySources,
            GitLabOrganizationLinkService organizationLinkService,
            GitLabNoteReconciliationService noteReconciliation,
            SyncTargetProvider syncTargetProvider,
            GitLabProjectAdmission admission,
            MeterRegistry meters) {
        this.admission = admission;
        this.unverifiedNoteParents = Counter.builder(GitLabMetrics.GITLAB_NOTE_RECONCILIATION_UNVERIFIED)
                .description("GitLab issues and merge requests whose note deletions a sweep could not check")
                .register(meters);
        // Registered at start, so that the first skipped sweep is an increase for the alert.
        this.skippedSweeps = Counter.builder(ScmMetrics.DELETION_SWEEPS_SKIPPED)
                .description(
                        "Deletion sweeps of one entity kind of one repository that deleted nothing for want of proof")
                .tag("provider", "gitlab")
                .register(meters);
        this.syncTargetProvider = syncTargetProvider;
        this.noteReconciliation = noteReconciliation;
        this.issueRepository = issueRepository;
        this.deletedIssues = deletedIssues;
        this.repositoryRepository = repositoryRepository;
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.gitLabProperties = gitLabProperties;
        this.repositorySources = repositorySources;
        this.organizationLinkService = organizationLinkService;
    }

    /** Which of the two entity classes a listing/diff pass is operating on. */
    private enum SweptEntity {
        ISSUE("issues", ISSUE_QUERY_DOCUMENT, "project.issues", "project.issuesEnabled"),
        MERGE_REQUEST(
                "merge requests",
                MERGE_REQUEST_QUERY_DOCUMENT,
                "project.mergeRequests",
                "project.mergeRequestsEnabled");

        private final String plural;
        private final String document;
        private final String field;

        /**
         * Path of the project-level flag that says whether this entity class exists upstream at all.
         * When it is off, GitLab's finder scopes the project out and returns an empty connection rather
         * than an error — the listing would otherwise look complete and authorize deleting everything.
         */
        private final String featureFlagPath;

        SweptEntity(String plural, String document, String field, String featureFlagPath) {
            this.plural = plural;
            this.document = document;
            this.field = field;
            this.featureFlagPath = featureFlagPath;
        }

        String countPath() {
            return field + ".count";
        }

        String nodesPath() {
            return field + ".nodes";
        }

        String pageInfoPath() {
            return field + ".pageInfo";
        }
    }

    /**
     * The upstream half of the set difference.
     *
     * <p>The two members are inseparable on purpose. Every abort path in this class still has a
     * populated accumulator, so a bare {@code Set} cannot distinguish "this project has 12 issues"
     * from "we read 12 of 4000 and then hit the rate limit" — and acting on the second reading deletes
     * 3988 live issues. Pairing the set with {@code complete} makes that mistake impossible to make
     * silently: callers must read the flag to reach the numbers.
     *
     * @param numbers  the upstream IIDs observed; meaningful for deletion ONLY when {@code complete}
     * @param ids      the provider IDs of the listed items, without the confidential ones: a hidden item with one of
     *                 them is shown again
     * @param startedAt when GitLab answered with the first page, by its own clock; {@code null} when it did not say it
     * @param complete whether the listing is provably the entire upstream set
     * @param reason   why the listing is incomplete; {@code null} when {@code complete}
     */
    record UpstreamListing(
            Set<Integer> numbers,
            Set<Long> ids,
            @Nullable Instant startedAt,
            boolean complete,
            @Nullable String reason) {
        /** The provider switched the entity's feature off for the repository. */
        static final String FEATURE_DISABLED = "featureDisabled";

        static UpstreamListing complete(Set<Integer> numbers, Set<Long> ids, @Nullable Instant startedAt) {
            return new UpstreamListing(numbers, ids, startedAt, true, null);
        }

        static UpstreamListing incomplete(String reason) {
            return new UpstreamListing(Set.of(), Set.of(), null, false, reason);
        }
    }

    /**
     * Outcome of sweeping one project.
     *
     * @param issuesTombstoned        issues erased or newly tombstoned
     * @param mergeRequestsTombstoned merge requests erased or newly tombstoned
     * @param skipped                 true when at least one entity class could not be swept because its
     *                                upstream listing was incomplete — the job should report warnings
     * @param featureOff              projects not swept for an entity class whose feature the owner switched
     *                                off; an expected state, so not a warning
     */
    public record SweepOutcome(
            int issuesTombstoned, int mergeRequestsTombstoned, int notesRemoved, boolean skipped, int featureOff) {
        static final SweepOutcome NOTHING = new SweepOutcome(0, 0, 0, false, 0);

        public int total() {
            return issuesTombstoned + mergeRequestsTombstoned + notesRemoved;
        }
    }

    /**
     * Sweeps every monitored project of a scope, reporting {@link SyncPhase#SWEEP} progress and
     * honoring cancellation between projects.
     *
     * <p>One project's failure never stops the pass: an unsweepable project is skipped and the rest
     * still get reconciled, because the alternative — one rate-limited project suppressing the sweep
     * for the whole connection — is how drift becomes permanent.
     *
     * @param scopeId the workspace/scope to sweep
     * @param handle  live job handle for progress + cancellation; {@code null} outside a recorded job
     */
    public SweepOutcome sweepScope(Long scopeId, @Nullable SyncExecutionHandle handle) {
        // One set of checkpoints for the whole pass, so a cancel is reported once however many projects it skips.
        var cancellation = new GitLabSyncReports.Cancellation(handle);
        // Only the connected instance's rows: another instance can host a project at the same path, and this
        // scope's credentials list only its own.
        List<Repository> repositories = ScmReadTarget.providerId(repositorySources, scopeId, IntegrationKind.GITLAB)
                .map(providerId -> repositoryRepository.findAllByWorkspaceMonitorsOnProvider(scopeId, providerId))
                .orElseGet(List::of);
        if (repositories.isEmpty()) {
            return SweepOutcome.NOTHING;
        }

        int issues = 0;
        int mergeRequests = 0;
        int notes = 0;
        boolean skipped = false;
        int featureOff = 0;
        int done = 0;
        int total = repositories.size();

        var unavailableTargets = syncTargetProvider.getSyncTargetsForScope(scopeId, IntegrationKind.GITLAB).stream()
                .filter(target -> syncTargetProvider.isRepositoryUnavailable(scopeId, target.id()))
                .toList();
        for (Repository repository : repositories) {
            if (unavailableTargets.stream()
                    .anyMatch(target -> target.repositoryNameWithOwner().equals(repository.getNameWithOwner())
                            || target.nativeId().equals(repository.getNativeId()))) {
                skipped = true;
                continue;
            }
            if (cancellation.stopsHere()) {
                log.info(
                        "GitLab deletion sweep cancelled between projects: scopeId={}, projectsSwept={},"
                                + " projectsRemaining={}",
                        scopeId,
                        done,
                        total - done);
                break;
            }
            report(
                    handle,
                    done,
                    total,
                    "Checking " + repository.getNameWithOwner() + " for deleted items",
                    repository.getNameWithOwner());

            SweepOutcome outcome;
            try {
                outcome = sweepRepository(scopeId, repository, cancellation);
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (RuntimeException e) {
                // sweepRepository is written not to throw, but a sweep must never be the reason a
                // reconciliation job fails — it is drift repair, not the sync itself.
                log.warn(
                        "GitLab deletion sweep failed for project, continuing: projectPath={}, scopeId={}, message={}",
                        sanitizeForLog(repository.getNameWithOwner()),
                        scopeId,
                        e.toString());
                skipped = true;
                done++;
                continue;
            }

            issues += outcome.issuesTombstoned();
            mergeRequests += outcome.mergeRequestsTombstoned();
            notes += outcome.notesRemoved();
            skipped = skipped || outcome.skipped();
            featureOff += outcome.featureOff();
            done++;
        }

        SweepOutcome scopeOutcome = new SweepOutcome(issues, mergeRequests, notes, skipped, featureOff);
        report(handle, done, total, sweepSummary(scopeOutcome), null);
        log.info(
                "GitLab deletion sweep finished: scopeId={}, projectsSwept={}, issuesTombstoned={},"
                        + " mergeRequestsTombstoned={}, degraded={}, featureOff={}",
                scopeId,
                done,
                issues,
                mergeRequests,
                skipped,
                featureOff);
        return scopeOutcome;
    }

    /** The one sentence the admin UI renders for the sweep's terminal report. */
    static String sweepSummary(SweepOutcome outcome) {
        String summary;
        if (outcome.total() == 0) {
            summary = outcome.skipped()
                    ? "Checked for deleted items: some projects could not be verified"
                    : "Checked for deleted items: none found";
        } else {
            summary = "Retired " + outcome.total() + " item" + (outcome.total() == 1 ? "" : "s") + " deleted upstream";
        }
        if (outcome.featureOff() == 0) {
            return summary;
        }
        return summary + ". Skipped " + outcome.featureOff() + " project" + (outcome.featureOff() == 1 ? "" : "s")
                + " with issues or merge requests switched off";
    }

    private static void report(
            @Nullable SyncExecutionHandle handle, int done, int total, String step, @Nullable String projectName) {
        if (handle != null) {
            handle.progress(done, total, SyncProgress.ofResource(SyncPhase.SWEEP, step, projectName, done, total));
        }
    }

    /**
     * Sweeps one project: tombstones every local issue and merge request that upstream no longer has.
     * Deletes nothing unless the corresponding upstream listing is provably complete.
     *
     * <p>The two entity classes are swept independently — an incomplete issue listing does not suppress
     * a provably complete merge-request sweep, and vice versa, because they are separate connections
     * with separate failure modes.
     *
     * @param scopeId    the workspace/scope owning the GitLab credentials
     * @param repository the local repository (GitLab project) to sweep
     * @param handle     the live job handle for progress and cooperative cancellation; may be
     *                   {@code null} when the sweep runs outside a recorded job
     */
    public SweepOutcome sweepRepository(Long scopeId, Repository repository, @Nullable SyncExecutionHandle handle) {
        return sweepRepository(scopeId, repository, new GitLabSyncReports.Cancellation(handle));
    }

    private SweepOutcome sweepRepository(
            Long scopeId, Repository repository, GitLabSyncReports.Cancellation cancellation) {
        return admission
                .capture(scopeId, repository)
                .map(read -> sweepRepository(scopeId, repository, cancellation, read))
                .orElse(SweepOutcome.NOTHING);
    }

    public SweepOutcome sweepRepository(
            Long scopeId,
            Repository repository,
            GitLabSyncReports.Cancellation cancellation,
            GitLabProjectAdmission.ProjectRead start) {
        String fullPath = repository.getNameWithOwner();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(fullPath), "<unknown>");

        if (fullPath == null || fullPath.isBlank()) {
            log.warn("Skipped GitLab deletion sweep: reason=blankProjectPath, scopeId={}", scopeId);
            return SweepOutcome.NOTHING;
        }

        if (cancellation.stopsHere()) {
            return SweepOutcome.NOTHING;
        }

        int issuesTombstoned = 0;
        int mergeRequestsTombstoned = 0;
        boolean skipped = false;
        boolean featureOff = false;

        for (SweptEntity entity : SweptEntity.values()) {
            if (cancellation.stopsHere()) {
                // An operator-requested cancel is not a degraded sweep; the job already finalizes CANCELLED.
                break;
            }
            if (!admission.current(start)) return SweepOutcome.NOTHING;
            // Each kind is a listing of its own: a token that was renewed during the one before authorizes this one.
            var read = admission.renewed(start);
            // Read the local side BEFORE the listing starts, and diff only this snapshot. The listing
            // takes many round trips; anything a webhook inserts while it runs is local but legitimately
            // absent from the pages already fetched, and diffing a post-listing read would tombstone it.
            // Snapshotting first makes the candidate set exactly "rows that existed before we started
            // looking" — the set the completeness guarantee actually covers. Items that arrive during the
            // window are left for the next sweep, by which point they are in the listing.
            Instant beforeListing = Instant.now();
            List<StoredItem> storedBeforeListing = stored(repository.getId(), entity);

            UpstreamListing listing = listUpstreamNumbers(read, fullPath, entity, safeProjectPath, cancellation);
            if (!admission.current(read)) return SweepOutcome.NOTHING;
            // First the items of which GitLab itself says that they do not exist. The others can only get a mark.
            if (listing.complete()) {
                var found = entity == SweptEntity.ISSUE
                        ? deletedIssues.eraseIssues(read, repository, listing.numbers(), cancellation::stopsHere)
                        : deletedIssues.eraseMergeRequests(
                                read, repository, listing.numbers(), cancellation::stopsHere);
                Set<Integer> numbers = found.numbers();
                storedBeforeListing = storedBeforeListing.stream()
                        .filter(item -> !numbers.contains(item.number()))
                        .toList();
                if (entity == SweptEntity.ISSUE) issuesTombstoned = numbers.size();
                else mergeRequestsTombstoned = numbers.size();
                skipped = skipped || !found.complete();
            }
            // The count cross-check inside the listing cannot see this one: an empty listing reconciles
            // with an upstream count of zero perfectly, so "complete" is earned without proving anything.
            // Wiping a whole project on that evidence is not a trade worth making, so demote it to the
            // same incomplete/degraded path every other doubt takes. `storedBeforeListing` is read through
            // a TYPE()-discriminated query, so an empty issue mirror is not masked by live merge requests
            // sharing the single `issue` table (and vice versa).
            if (listing.complete()
                    && listing.numbers().isEmpty()
                    && storedBeforeListing.stream().anyMatch(item -> item.deletedAt() == null)) {
                listing = UpstreamListing.incomplete("emptyUpstreamWithLiveMirror");
            }
            if (!listing.complete()) {
                // A project that switched a feature off is an expected state, not a fault.
                boolean expected = UpstreamListing.FEATURE_DISABLED.equals(listing.reason());
                featureOff = featureOff || expected;
                skipped = skipped || !expected;
                // A cancel is an order, not a listing that could not be proven.
                if (!expected && !"cancelled".equals(listing.reason())) skippedSweeps.increment();
                log.atLevel(expected ? Level.INFO : Level.WARN)
                        .addKeyValue("event.name", "integration.deletion_sweep.skipped")
                        .addKeyValue("integration.kind", "gitlab")
                        .addKeyValue("reason", listing.reason())
                        .log(
                                "Skipped GitLab deletion sweep, deleted nothing: reason={}, entity={}, repositoryId={},"
                                        + " scopeId={}",
                                listing.reason(),
                                entity.plural,
                                repository.getId(),
                                scopeId);
                continue;
            }
            // The listing can outlast the monitor, the connection or the group link it was started under, so the
            // authority to write is checked again in the transaction that writes.
            var changes = new ListedItems(listing.numbers(), listing.ids()).changes(storedBeforeListing);
            Instant listedAt = Objects.requireNonNullElse(listing.startedAt(), beforeListing);
            Integer tombstoned = admission
                    .write(
                            read,
                            () -> organizationLinkService.mayWriteRepository(scopeId, repository)
                                    ? apply(
                                            repository.getId(),
                                            repository.getProviderId(),
                                            entity,
                                            changes,
                                            listedAt,
                                            safeProjectPath)
                                    : null)
                    .orElse(null);
            if (tombstoned == null) {
                if (!admission.current(read)) return SweepOutcome.NOTHING;
                skipped = true;
                skippedSweeps.increment();
                String reason = admission.renewed(start).equals(read) ? "repositoryNotThisScopes" : "tokenRenewed";
                log.atWarn()
                        .addKeyValue("event.name", "integration.deletion_sweep.skipped")
                        .addKeyValue("integration.kind", "gitlab")
                        .addKeyValue("reason", reason)
                        .log(
                                "Skipped GitLab deletion sweep, deleted nothing: reason={}, entity={}, projectPath={},"
                                        + " scopeId={}",
                                reason,
                                entity.plural,
                                safeProjectPath,
                                scopeId);
                continue;
            }
            if (entity == SweptEntity.ISSUE) {
                issuesTombstoned += tombstoned;
            } else {
                mergeRequestsTombstoned += tombstoned;
            }
        }

        var noteOutcome = noteReconciliation.reconcileRepository(scopeId, repository, cancellation, start);
        unverifiedNoteParents.increment(noteOutcome.unverified());
        if (!admission.current(start)) return SweepOutcome.NOTHING;
        return new SweepOutcome(
                issuesTombstoned,
                mergeRequestsTombstoned,
                noteOutcome.removed(),
                skipped || noteOutcome.skipped(),
                featureOff ? 1 : 0);
    }

    private List<StoredItem> stored(long repositoryId, SweptEntity entity) {
        return entity == SweptEntity.ISSUE
                ? issueRepository.findStoredIssues(repositoryId)
                : issueRepository.findStoredPullRequests(repositoryId);
    }

    /**
     * Writes what the complete listing changes. A hidden item gets {@code listedAt} as its time, because a late event is
     * compared with it ({@link ListedItems#keepsHidden}). An item that a listing with a later start hid stays hidden.
     *
     * @return the number of items hidden
     */
    private int apply(
            long repositoryId,
            Long providerId,
            SweptEntity entity,
            ListedItemChanges changes,
            Instant listedAt,
            String safeProjectPath) {
        boolean issues = entity == SweptEntity.ISSUE;
        int shown = 0;
        if (!changes.show().isEmpty()) {
            shown = issues
                    ? issueRepository.showIssues(repositoryId, providerId, changes.show(), listedAt)
                    : issueRepository.showPullRequests(repositoryId, providerId, changes.show(), listedAt);
        }
        int tombstoned = 0;
        if (!changes.hide().isEmpty()) {
            // Type-discriminated write: on GitLab, issue IIDs and merge-request IIDs are separate per-project
            // namespaces (issue #5 and MR !5 coexist), and both share the single-table `issue` table. A
            // type-blind UPDATE keyed on (repository_id, number) would tombstone a live MR when an issue with
            // the same IID is swept (and vice versa). Target only the class this pass proved complete.
            tombstoned = issues
                    ? issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(repositoryId, changes.hide(), listedAt)
                    : issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(
                            repositoryId, changes.hide(), listedAt);
        }
        if (shown > 0 || tombstoned > 0) {
            log.info(
                    "GitLab deletion sweep changed the mirror: entity={}, projectPath={}, repoId={}, tombstoned={},"
                            + " shown={}",
                    entity.plural,
                    safeProjectPath,
                    repositoryId,
                    tombstoned,
                    shown);
        }
        return tombstoned;
    }

    /**
     * Enumerates the complete upstream IID set for one entity class of one project.
     *
     * <p>Structured so that {@code complete} can only be reported at the single clean exit: the loop
     * returns {@link UpstreamListing#incomplete} from every other path, so a future edit that adds a
     * new failure mode and forgets about it fails safe by default rather than authorizing a deletion.
     */
    private UpstreamListing listUpstreamNumbers(
            GitLabProjectAdmission.ProjectRead read,
            String fullPath,
            SweptEntity entity,
            String safeProjectPath,
            GitLabSyncReports.Cancellation cancellation) {
        long scopeId = read.connection().workspaceId();
        String context = entity.plural + " numbers for " + safeProjectPath;

        Set<Integer> numbers = new LinkedHashSet<>();
        Set<Long> ids = new HashSet<>();
        String cursor = null;
        String previousCursor = null;
        int page = 0;
        int reportedCount = -1;
        var answeredAt = new AtomicReference<@Nullable Instant>();
        Instant startedAt = null;

        HttpGraphQlClient client;
        try {
            client =
                    graphQlClientProvider.forScope(scopeId, gitLabProperties.extendedGraphqlTimeout(), answeredAt::set);
        } catch (RuntimeException e) {
            log.warn("GitLab deletion sweep listing failed: context={}, message={}", context, e.toString());
            return UpstreamListing.incomplete("listingThrew");
        }
        while (true) {
            if (cancellation.stopsHere()) {
                return UpstreamListing.incomplete("cancelled");
            }
            if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                // The cap is a runaway guard, not a stopping condition: the set beyond it is unread, so
                // everything past it would look deleted.
                return UpstreamListing.incomplete("paginationCapReached");
            }

            try {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return UpstreamListing.incomplete("interrupted");
            }

            int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
            int pageSize = GitLabSyncConstants.adaptPageSize(SWEEP_PAGE_SIZE, remaining);

            ClientGraphQlResponse response;
            try {
                response = ScmGraphQlRead.execute(client.documentName(entity.document)
                        .variable("fullPath", fullPath)
                        .variable("first", pageSize)
                        .variable("after", cursor));
            } catch (RuntimeException e) {
                // Includes the block() timeout and any transport failure. Whatever the cause, the set is
                // short — refuse it.
                log.warn(
                        "GitLab deletion sweep listing failed: context={}, page={}, message={}",
                        context,
                        page,
                        e.toString());
                return UpstreamListing.incomplete("listingThrew");
            }

            if (page == 0) startedAt = answeredAt.get();

            var handleResult = responseHandler.handle(response, context, log);
            if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                return UpstreamListing.incomplete("graphQlError");
            }

            // Interrogate the feature flag before believing a single node. A project with Issues (or
            // Merge Requests) switched off is scoped out by GitLab's finder, so the connection comes back
            // empty and well-formed — the exact shape of "this project has nothing", which would tombstone
            // the entire mirrored set. Only an explicit `false` aborts: a null (older GitLab, restricted
            // field) leaves the decision to the emptiness guard rather than blocking every sweep.
            if (Boolean.FALSE.equals(readBooleanField(Objects.requireNonNull(response), entity.featureFlagPath))) {
                return UpstreamListing.incomplete(UpstreamListing.FEATURE_DISABLED);
            }

            int pageCount;
            List<Integer> pageNumbers;
            GitLabPageInfo pageInfo;
            try {
                // A different project can take the path between any two pages.
                if (!("gid://gitlab/Project/" + read.nativeId())
                        .equals(response.field("project.id").getValue())) {
                    return UpstreamListing.incomplete("projectIdNotConfirmed");
                }
                Object countField = Objects.requireNonNull(response)
                        .field(entity.countPath())
                        .getValue();
                pageCount = countField instanceof Number n ? n.intValue() : -1;

                @SuppressWarnings({"unchecked", "rawtypes"})
                List<Map<String, Object>> nodes = (List) Objects.requireNonNull(response)
                        .field(entity.nodesPath())
                        .toEntityList(Map.class);
                pageNumbers = new ArrayList<>(nodes == null ? 0 : nodes.size());
                if (nodes != null) {
                    for (Map<String, Object> node : nodes) {
                        Integer iid = parseIid(node == null ? null : node.get("iid"));
                        if (iid == null) {
                            // A node whose IID we cannot read would be silently absent from the upstream
                            // set and could make a live local row look deleted. Refuse the whole listing.
                            log.warn(
                                    "GitLab deletion sweep saw an unparseable IID: context={}, page={}", context, page);
                            return UpstreamListing.incomplete("unparseableIid");
                        }
                        pageNumbers.add(iid);
                        // GitLab lists a confidential issue too when the token may read it. Only an explicit false is
                        // proof that everybody who reads the project may read the issue.
                        boolean readable =
                                entity != SweptEntity.ISSUE || Boolean.FALSE.equals(node.get("confidential"));
                        if (readable && node.get("id") instanceof String gid)
                            ids.add(GitLabSyncConstants.extractNumericId(gid));
                    }
                }

                pageInfo = Objects.requireNonNull(response)
                        .field(entity.pageInfoPath())
                        .toEntity(GitLabPageInfo.class);
            } catch (RuntimeException e) {
                log.warn(
                        "GitLab deletion sweep decode failed: context={}, page={}, message={}, cause={}",
                        context,
                        page,
                        e.toString(),
                        NestedExceptionUtils.getMostSpecificCause(e).toString());
                return UpstreamListing.incomplete("decodeFailed");
            }

            if (pageCount < 0) {
                // GitLab always returns count for these connections; its absence removes the only proof
                // of completeness we have, so decline rather than trust an unverifiable listing.
                return UpstreamListing.incomplete("missingCount");
            }

            numbers.addAll(pageNumbers);
            reportedCount = pageCount;

            if (pageInfo == null || !pageInfo.hasNextPage()) {
                break;
            }
            cursor = pageInfo.endCursor();
            if (cursor == null) {
                // hasNextPage without a cursor: there is more and we cannot ask for it.
                return UpstreamListing.incomplete("missingCursor");
            }
            if (responseHandler.isPaginationLoop(cursor, previousCursor, context, log)) {
                return UpstreamListing.incomplete("paginationLoop");
            }
            previousCursor = cursor;
            page++;

            try {
                Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return UpstreamListing.incomplete("interrupted");
            }
        }

        // The listing claims to be whole; make it prove it against the server's own count. This is the
        // check that catches a silent truncation, which is the one failure that looks exactly like a
        // small project and would otherwise authorize deleting everything past the cut.
        if (numbers.size() != reportedCount) {
            log.warn(
                    "GitLab deletion sweep listing did not reconcile with upstream count, deleting nothing:"
                            + " context={}, received={}, count={}",
                    context,
                    numbers.size(),
                    reportedCount);
            return UpstreamListing.incomplete("countMismatch");
        }

        return UpstreamListing.complete(numbers, ids, startedAt);
    }

    /**
     * Reads a boolean scalar out of a response without letting a missing or undecodable field become an
     * exception. Returns {@code null} for "not answered" so callers can distinguish it from {@code false}
     * — the distinction matters, because only an explicit {@code false} is evidence of anything.
     */
    @Nullable
    private static Boolean readBooleanField(ClientGraphQlResponse response, String path) {
        try {
            ClientResponseField field = Objects.requireNonNull(response).field(path);
            Object value = field == null ? null : field.getValue();
            return value instanceof Boolean bool ? bool : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Nullable
    private static Integer parseIid(@Nullable Object iidObj) {
        if (iidObj == null) {
            return null;
        }
        if (iidObj instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(iidObj).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
