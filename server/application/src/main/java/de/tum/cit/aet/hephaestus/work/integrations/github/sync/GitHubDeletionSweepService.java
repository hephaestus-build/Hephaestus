package de.tum.cit.aet.hephaestus.work.integrations.github.sync;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubListedPage;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubDeletedIssues;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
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
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigInteger;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Deletion reconciliation for issues and pull requests — the half of "sync" that upserts cannot do.
 *
 * <p>Every other GitHub sync path is upsert-only, so an issue or pull request removed upstream
 * survives locally forever: it is caught only by a webhook, and this deployment's webhooks are not
 * redeliverable (ADR-0008), so a single missed delivery leaves a phantom row that permanently
 * inflates the per-repository counts the admin UI reports. For pull requests it is worse than
 * unreliable — GitHub has no {@code pull_request.deleted} action at all, so a pull request that
 * disappears (repository transfer, staff removal) has no event to miss and no code path to catch it.
 * This sweep is the only mechanism that closes either gap.
 *
 * <p>The method is a set difference. For each repository it enumerates the complete upstream number
 * set with a number-only GraphQL query ({@code GetRepositoryIssueNumbers} /
 * {@code GetRepositoryPullRequestNumbers}, ~1 rate-limit point per 100 items, versus ~59 for one
 * page of the content query), diffs it against the live local numbers, and tombstones the remainder.
 * It follows the {@code removeStale*} precedent already established for labels, milestones and
 * collaborators rather than inventing a second shape for the same idea.
 *
 * <h2>Fail-closed</h2>
 *
 * A sweep that deletes on bad data is far worse than the phantom row it exists to remove, because
 * the phantom is visible and a wrong deletion is not. So deletion is authorized by
 * <em>provable completeness</em> and nothing else: {@link UpstreamListing#complete()} is true only
 * when pagination ran to {@code hasNextPage == false} with no rate-limit abort, no GraphQL error, no
 * thrown exception, no page-cap truncation, no cancellation, a node count that agrees exactly
 * with the server's own {@code totalCount}, and the mirrored repository's own id on every page. Any
 * doubt — including any doubt this code did not anticipate, since the flag starts {@code false} and is
 * set only on the one clean exit — skips the
 * repository entirely and deletes nothing. A partial listing is never merged with a previous one.
 *
 * <h3>An empty listing is not evidence of an empty repository</h3>
 *
 * The completeness proof above is a proof about <em>pagination</em>, and pagination is trivially
 * "complete" for a listing that returned nothing: {@code 0 == 0} satisfies the {@code totalCount}
 * cross-check exactly as well as {@code 4000 == 4000} does. That is the one shape where the strongest
 * check in this class has no discriminating power at all, and it authorizes tombstoning the whole
 * repository. Two further guards close it, both fail-closed:
 *
 * <ol>
 *   <li><b>{@code featureDisabled}</b> — a repository whose Issues feature is switched off still answers
 *       the {@code issues} connection, with zero nodes and {@code totalCount: 0}. That is indexing
 *       state, not deletion: turning Issues back on returns every issue. The sweep selects
 *       {@code repository.hasIssuesEnabled} alongside the connection and refuses the listing when it is
 *       explicitly {@code false}. Pull requests have no equivalent toggle in GitHub's schema, so only
 *       the issue half carries a flag.
 *   <li><b>{@code emptyUpstreamWithLiveMirror}</b> — independently of any flag, a provably-complete but
 *       <em>empty</em> upstream listing is refused whenever the mirror still holds live rows of that
 *       class. The two readings of that combination are "every issue in the repository was deleted since
 *       the last sync" and "something about this listing is wrong (a narrowed token, an unannounced
 *       feature toggle, a vendor bug)". The first is rare. To be wrong
 *       about the second costs the whole repository. So the sweep declines and reports degraded
 *       rather than deleting on the least trustworthy evidence it can receive.
 * </ol>
 *
 * <p>The cost of both guards is bounded and known: a repository whose pull requests really are all gone
 * keeps its phantom rows until a human notices. That is the deliberately cheaper failure. An issue is first asked for
 * itself ({@code DeletedIssues}), also after an empty listing.
 *
 * <h3>A name is not the repository</h3>
 *
 * The query asks by name, and GitHub gives a free name to another repository. Such an answer is whole and says nothing
 * about the mirrored items, so every page must carry the id of the mirrored repository.
 *
 * <p>Only an issue that GitHub itself calls deleted is erased ({@link GitHubDeletedIssues}). For all else it is a
 * tombstone rather than row deletion: see {@code Issue#deletedAt}.
 * {@code IssueRepository.upsertCore} clears the tombstone when a sync writes the item again. An incremental sync reads
 * only changed items, so the sweep itself also shows a hidden item again when a complete listing names its ID.
 */
@Service
public class GitHubDeletionSweepService {

    private static final Logger log = LoggerFactory.getLogger(GitHubDeletionSweepService.class);

    private static final String ISSUE_QUERY_DOCUMENT = "GetRepositoryIssueNumbers";
    private static final String PULL_REQUEST_QUERY_DOCUMENT = "GetRepositoryPullRequestNumbers";

    /**
     * The connection maximum. Unlike the content queries — which pay ~59 points per page and so run
     * at 25 — a number-only page costs ~1 point regardless of size, so the largest legal page is
     * strictly cheapest: it minimises both round trips and total points for a given repository.
     */
    private static final int SWEEP_PAGE_SIZE = 100;

    private static final int MAX_RETRY_ATTEMPTS = 3;

    private final IssueRepository issueRepository;
    private final GitHubDeletedIssues deletedIssues;
    private final RepositoryRepository repositoryRepository;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;
    private final GitHubSyncProperties syncProperties;
    private final SyncTargetProvider syncTargetProvider;
    private final SourceWrites sourceWrites;
    private final Counter skippedSweeps;

    public GitHubDeletionSweepService(
            IssueRepository issueRepository,
            GitHubDeletedIssues deletedIssues,
            RepositoryRepository repositoryRepository,
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubGraphQlSyncCoordinator graphQlSyncHelper,
            GitHubSyncProperties syncProperties,
            SyncTargetProvider syncTargetProvider,
            SourceWrites sourceWrites,
            MeterRegistry meters) {
        this.issueRepository = issueRepository;
        this.deletedIssues = deletedIssues;
        this.repositoryRepository = repositoryRepository;
        this.graphQlClientProvider = graphQlClientProvider;
        this.graphQlSyncHelper = graphQlSyncHelper;
        this.syncProperties = syncProperties;
        this.syncTargetProvider = syncTargetProvider;
        this.sourceWrites = sourceWrites;
        // Registered at start, so that the first skipped sweep is an increase for the alert.
        this.skippedSweeps = Counter.builder(ScmMetrics.DELETION_SWEEPS_SKIPPED)
                .description(
                        "Deletion sweeps of one entity kind of one repository that deleted nothing for want of proof")
                .tag("provider", "github")
                .register(meters);
    }

    /** Which of the two entity classes a listing/diff pass is operating on. */
    private enum SweptEntity {
        ISSUE("issues", ISSUE_QUERY_DOCUMENT, "repository.issues", "repository.hasIssuesEnabled"),
        // GitHub has no repository-level toggle for pull requests — they cannot be switched off — so
        // there is no flag to interrogate here. The emptiness guard still covers this class.
        PULL_REQUEST("pull requests", PULL_REQUEST_QUERY_DOCUMENT, "repository.pullRequests", null);

        private final String plural;
        private final String document;
        private final String field;

        /**
         * Path of the repository-level flag that says whether this entity class is switched on upstream,
         * or {@code null} when the vendor has no such toggle. A disabled feature answers the connection
         * with zero nodes rather than an error, which would otherwise read as a complete empty listing.
         */
        @Nullable
        private final String featureFlagPath;

        SweptEntity(String plural, String document, String field, @Nullable String featureFlagPath) {
            this.plural = plural;
            this.document = document;
            this.field = field;
            this.featureFlagPath = featureFlagPath;
        }
    }

    /**
     * The upstream half of the set difference.
     *
     * <p>The two members are inseparable on purpose. Every abort path in this class still has a
     * populated accumulator, so a bare {@code Set} cannot distinguish "this repository has 12 issues"
     * from "we read 12 of 4000 and then hit the rate limit" — and acting on the second reading
     * deletes 3988 live issues. Pairing the set with {@code complete} makes that mistake impossible
     * to make silently: callers must read the flag to reach the numbers.
     *
     * @param numbers  the upstream numbers observed; meaningful for deletion ONLY when {@code complete}
     * @param ids      the provider IDs of the listed items: a hidden item with one of them is shown again
     * @param complete whether the listing is provably the entire upstream set
     * @param reason   why the listing is incomplete; {@code null} when {@code complete}
     */
    record UpstreamListing(
            Set<Integer> numbers,
            Set<Long> ids,
            boolean complete,
            @Nullable String reason) {
        /** The provider switched the entity's feature off for the repository. */
        static final String FEATURE_DISABLED = "featureDisabled";

        static UpstreamListing complete(Set<Integer> numbers, Set<Long> ids) {
            return new UpstreamListing(numbers, ids, true, null);
        }

        static UpstreamListing incomplete(String reason) {
            return new UpstreamListing(Set.of(), Set.of(), false, reason);
        }
    }

    /**
     * Outcome of sweeping one repository.
     *
     * @param issuesTombstoned       issues newly tombstoned
     * @param pullRequestsTombstoned pull requests newly tombstoned
     * @param skipped                true when at least one entity class could not be swept because its
     *                               upstream listing was incomplete — the job should report warnings
     * @param featureOff             repositories not swept for an entity class whose feature the owner
     *                               switched off; an expected state, so not a warning
     */
    public record SweepOutcome(int issuesTombstoned, int pullRequestsTombstoned, boolean skipped, int featureOff) {
        static final SweepOutcome NOTHING = new SweepOutcome(0, 0, false, 0);

        public int total() {
            return issuesTombstoned + pullRequestsTombstoned;
        }
    }

    /**
     * Sweeps every monitored repository of a scope that the sync covers, reporting {@link SyncPhase#SWEEP} progress and
     * honoring cancellation between repositories.
     *
     * <p>One repository's failure never stops the pass: an unsweepable repository is skipped and the
     * rest still get reconciled, because the alternative — one rate-limited repository suppressing
     * the sweep for the whole connection — is how drift becomes permanent.
     *
     * @param scopeId the workspace/scope to sweep
     * @param handle  live job handle for progress + cancellation; {@code null} outside a recorded job
     */
    public SweepOutcome sweepScope(Long scopeId, @Nullable SyncExecutionHandle handle) {
        // The operator's lists can keep a monitored repository out of the sync, and then the sweep leaves it alone too.
        List<SyncTargetProvider.SyncTarget> targets =
                syncTargetProvider.getSyncTargetsForScope(scopeId, IntegrationKind.GITHUB);
        Set<Long> synced =
                targets.stream().map(SyncTargetProvider.SyncTarget::nativeId).collect(Collectors.toSet());
        var connection = sourceWrites.begin(scopeId, IntegrationKind.GITHUB).connection();
        List<Repository> repositories =
                repositoryRepository.findMonitoredOnConnection(scopeId, connection.connectionId()).stream()
                        .filter(repository -> synced.contains(repository.getNativeId()))
                        .toList();
        if (repositories.isEmpty()) {
            return SweepOutcome.NOTHING;
        }

        int issues = 0;
        int pullRequests = 0;
        boolean skipped = false;
        int featureOff = 0;
        int done = 0;
        int total = repositories.size();

        // GitHub no longer answers for these, so their stored names prove nothing until a sync finds them again.
        Set<Long> unavailable = targets.stream()
                .filter(target -> syncTargetProvider.isRepositoryUnavailable(scopeId, target.id()))
                .map(SyncTargetProvider.SyncTarget::nativeId)
                .collect(Collectors.toSet());
        for (Repository repository : repositories) {
            if (stops(handle)) {
                log.info(
                        "Deletion sweep cancelled between repositories: scopeId={}, reposSwept={}, reposRemaining={}",
                        scopeId,
                        done,
                        total - done);
                break;
            }
            if (unavailable.contains(repository.getNativeId())) {
                skipped = true;
                done++;
                continue;
            }
            report(
                    handle,
                    done,
                    total,
                    "Checking " + repository.getNameWithOwner() + " for deleted items",
                    repository.getNameWithOwner());

            SweepOutcome outcome;
            try {
                outcome = sweepRepository(scopeId, repository, handle);
            } catch (RuntimeException e) {
                rethrowIfStopped(e);
                // A failure confined to one repository does not prevent drift repair in the others.
                log.warn(
                        "Deletion sweep failed for repository, continuing: repoName={}, scopeId={}, message={}",
                        sanitizeForLog(repository.getNameWithOwner()),
                        scopeId,
                        e.toString());
                skipped = true;
                done++;
                continue;
            }

            issues += outcome.issuesTombstoned();
            pullRequests += outcome.pullRequestsTombstoned();
            skipped = skipped || outcome.skipped();
            featureOff += outcome.featureOff();
            done++;
        }

        SweepOutcome scopeOutcome = new SweepOutcome(issues, pullRequests, skipped, featureOff);
        report(handle, done, total, sweepSummary(scopeOutcome), null);
        log.info(
                "Deletion sweep finished: scopeId={}, reposSwept={}, issuesTombstoned={}, pullRequestsTombstoned={},"
                        + " degraded={}, featureOff={}",
                scopeId,
                done,
                issues,
                pullRequests,
                skipped,
                featureOff);
        return scopeOutcome;
    }

    /** The one sentence the admin UI renders for the sweep's terminal report. */
    static String sweepSummary(SweepOutcome outcome) {
        String summary;
        if (outcome.total() == 0) {
            summary = outcome.skipped()
                    ? "Checked for deleted items: some repositories could not be verified"
                    : "Checked for deleted items: none found";
        } else {
            summary = "Retired " + outcome.total() + " item" + (outcome.total() == 1 ? "" : "s") + " deleted upstream";
        }
        if (outcome.featureOff() == 0) {
            return summary;
        }
        return summary + ". Skipped " + outcome.featureOff() + " repositor" + (outcome.featureOff() == 1 ? "y" : "ies")
                + " with issues or pull requests switched off";
    }

    private static void report(
            @Nullable SyncExecutionHandle handle, int done, int total, String step, @Nullable String repositoryName) {
        if (handle != null) {
            handle.progress(done, total, SyncProgress.ofResource(SyncPhase.SWEEP, step, repositoryName, done, total));
        }
    }

    /**
     * Sweeps one repository: tombstones every local issue and pull request that upstream no longer
     * has. Deletes nothing unless the corresponding upstream listing is provably complete.
     *
     * <p>The two entity classes are swept independently — an incomplete issue listing does not
     * suppress a provably complete pull-request sweep, and vice versa, because they are separate
     * connections with separate failure modes.
     *
     * @param scopeId    the workspace/scope owning the GitHub credentials
     * @param repository the local repository to sweep
     * @param handle     the live job handle for progress and cooperative cancellation; may be
     *                   {@code null} when the sweep runs outside a recorded job
     */
    public SweepOutcome sweepRepository(Long scopeId, Repository repository, @Nullable SyncExecutionHandle handle) {
        String nameWithOwner = repository.getNameWithOwner();
        String safeNameWithOwner = Objects.requireNonNullElse(sanitizeForLog(nameWithOwner), "null");

        Optional<RepositoryOwnerAndName> parsed = GitHubRepositoryNameParser.parse(nameWithOwner);
        if (parsed.isEmpty()) {
            log.warn("Skipped deletion sweep: reason=unparseableRepositoryName, repoName={}", safeNameWithOwner);
            return SweepOutcome.NOTHING;
        }

        if (stops(handle)) {
            return SweepOutcome.NOTHING;
        }

        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        int issuesTombstoned = 0;
        int pullRequestsTombstoned = 0;
        boolean skipped = false;
        boolean featureOff = false;

        for (SweptEntity entity : SweptEntity.values()) {
            if (stops(handle)) {
                // Do not mark this a "skip" warning: an operator-requested cancel is not a degraded
                // sweep, and the job already finalizes CANCELLED.
                break;
            }
            // Read the local side BEFORE the listing starts, and diff only this snapshot. The
            // listing takes many round trips; anything a webhook inserts while it runs is local but
            // legitimately absent from the pages already fetched, and diffing a post-listing read
            // would tombstone it. Snapshotting first makes the candidate set exactly "rows that
            // existed before we started looking", which is the set the completeness guarantee
            // actually covers. Items that arrive during the window are simply left for the next
            // sweep, by which point they are in the listing.
            Instant beforeListing = Instant.now();
            List<StoredItem> storedBeforeListing = stored(repository.getId(), entity);

            UpstreamListing listing = listUpstreamNumbers(
                    grant, parsed.get(), repository.getNativeId(), entity, safeNameWithOwner, handle);
            // First the issues of which GitHub itself says that they were deleted. The others can only get a mark.
            if (entity == SweptEntity.ISSUE && listing.complete()) {
                var found = deletedIssues.erase(grant, repository, listing.numbers(), () -> stops(handle));
                Set<Integer> numbers = found.numbers();
                storedBeforeListing = storedBeforeListing.stream()
                        .filter(item -> !numbers.contains(item.number()))
                        .toList();
                issuesTombstoned = numbers.size();
                skipped = skipped || !found.complete();
            }
            // The totalCount cross-check inside the listing cannot see this one: an empty listing
            // reconciles with a totalCount of zero perfectly, so "complete" is earned without proving
            // anything. Wiping a whole repository on that evidence is not a trade worth making, so demote
            // it to the same incomplete/degraded path every other doubt takes. `storedBeforeListing` is
            // read through a TYPE()-discriminated query, so an empty issue mirror is not masked by live
            // pull requests sharing the single `issue` table (and vice versa).
            if (listing.complete()
                    && listing.numbers().isEmpty()
                    && storedBeforeListing.stream().anyMatch(item -> item.deletedAt() == null)) {
                listing = UpstreamListing.incomplete("emptyUpstreamWithLiveMirror");
            }
            if (!listing.complete()) {
                // A repository that switched a feature off is an expected state, not a fault.
                boolean expected = UpstreamListing.FEATURE_DISABLED.equals(listing.reason());
                featureOff = featureOff || expected;
                skipped = skipped || !expected;
                // A cancel is an order, not a listing that could not be proven.
                if (!expected && !"cancelled".equals(listing.reason())) skippedSweeps.increment();
                log.atLevel(expected ? Level.INFO : Level.WARN)
                        .addKeyValue("event.name", "integration.deletion_sweep.skipped")
                        .addKeyValue("integration.kind", "github")
                        .addKeyValue("reason", listing.reason())
                        .log(
                                "Skipped deletion sweep, deleted nothing: reason={}, entity={}, repositoryId={},"
                                        + " scopeId={}",
                                listing.reason(),
                                entity.plural,
                                repository.getId(),
                                scopeId);
                continue;
            }
            var changes = new ListedItems(listing.numbers(), listing.ids()).changes(storedBeforeListing);
            int tombstoned = sourceWrites.write(
                    grant,
                    () -> apply(
                            repository.getId(),
                            repository.getProviderId(),
                            entity,
                            changes,
                            beforeListing,
                            safeNameWithOwner));
            if (entity == SweptEntity.ISSUE) {
                issuesTombstoned += tombstoned;
            } else {
                pullRequestsTombstoned = tombstoned;
            }
        }

        return new SweepOutcome(issuesTombstoned, pullRequestsTombstoned, skipped, featureOff ? 1 : 0);
    }

    private List<StoredItem> stored(long repositoryId, SweptEntity entity) {
        return entity == SweptEntity.ISSUE
                ? issueRepository.findStoredIssues(repositoryId)
                : issueRepository.findStoredPullRequests(repositoryId);
    }

    /**
     * Writes what the complete listing changes. An item that something hid after {@code beforeListing} stays hidden,
     * because the listing can be older than that.
     *
     * @return the number of items hidden
     */
    private int apply(
            long repositoryId,
            Long providerId,
            SweptEntity entity,
            ListedItemChanges changes,
            Instant beforeListing,
            String safeNameWithOwner) {
        boolean issues = entity == SweptEntity.ISSUE;
        int shown = 0;
        if (!changes.show().isEmpty()) {
            shown = issues
                    ? issueRepository.showIssues(repositoryId, providerId, changes.show(), beforeListing)
                    : issueRepository.showPullRequests(repositoryId, providerId, changes.show(), beforeListing);
        }
        int tombstoned = 0;
        if (!changes.hide().isEmpty()) {
            // Type-discriminated write: issues and pull requests share the single-table `issue` table, so a
            // type-blind UPDATE keyed on (repository_id, number) would tombstone the wrong discriminator when
            // the two share a number. GitHub's numbers are shared across the namespace, but the write must
            // still target the class it just proved complete — never the other one. See IssueRepository.
            tombstoned = issues
                    ? issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(
                            repositoryId, changes.hide(), Instant.now())
                    : issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(
                            repositoryId, changes.hide(), Instant.now());
        }
        if (shown > 0 || tombstoned > 0) {
            log.info(
                    "Deletion sweep changed the mirror: entity={}, repoName={}, repoId={}, tombstoned={}, shown={}",
                    entity.plural,
                    safeNameWithOwner,
                    repositoryId,
                    tombstoned,
                    shown);
        }
        return tombstoned;
    }

    /**
     * Enumerates the complete upstream number set for one entity class of one repository.
     *
     * <p>Structured so that {@code complete} can only be reported at the single clean exit: the loop
     * returns {@link UpstreamListing#incomplete} from every other path, so a future edit that adds a
     * new failure mode and forgets about it fails safe by default rather than authorizing a deletion.
     */
    private UpstreamListing listUpstreamNumbers(
            SourceGrant grant,
            RepositoryOwnerAndName ownerAndName,
            Long nativeId,
            SweptEntity entity,
            String safeNameWithOwner,
            @Nullable SyncExecutionHandle handle) {
        long scopeId = grant.workspaceId();
        HttpGraphQlClient client =
                graphQlClientProvider.forConnection(scopeId, grant.connection(), syncProperties.graphqlTimeout());

        Set<Integer> numbers = new LinkedHashSet<>();
        Set<Long> ids = new HashSet<>();
        String cursor = null;
        int retryAttempt = 0;
        int pageCount = 0;
        int reportedTotalCount = -1;

        while (true) {
            if (stops(handle)) {
                return UpstreamListing.incomplete("cancelled");
            }
            if (pageCount >= MAX_PAGINATION_PAGES) {
                // The cap is a runaway guard, not a stopping condition: the set beyond it is unread,
                // so everything past it would look deleted.
                return UpstreamListing.incomplete("paginationCapReached");
            }
            pageCount++;

            ClientGraphQlResponse response;
            try {
                response = ScmGraphQlRead.execute(client.documentName(entity.document)
                        .variable("owner", ownerAndName.owner())
                        .variable("name", ownerAndName.name())
                        .variable("first", SWEEP_PAGE_SIZE)
                        .variable("after", cursor));
            } catch (RuntimeException e) {
                rethrowIfStopped(e);
                // Includes an outage that the client's repeats did not pass, and the end of its time. Whatever the
                // cause, the set is short — refuse it.
                log.warn(
                        "Deletion sweep listing failed: entity={}, repoName={}, page={}, message={}",
                        entity.plural,
                        safeNameWithOwner,
                        pageCount,
                        e.toString());
                return UpstreamListing.incomplete("listingThrew");
            }

            if (response == null || !response.isValid()) {
                var classification = graphQlSyncHelper.classifyGraphQlErrors(response);
                if (classification != null
                        && graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                                classification,
                                retryAttempt,
                                MAX_RETRY_ATTEMPTS,
                                "deletion sweep",
                                "repoName",
                                safeNameWithOwner,
                                log))) {
                    // The coordinator already slept; retry the SAME cursor so no page is skipped.
                    retryAttempt++;
                    pageCount--;
                    continue;
                }
                return UpstreamListing.incomplete("graphQlError");
            }

            if (!GitHubListedPage.belongsTo(response, "repository.databaseId", nativeId)) {
                return UpstreamListing.incomplete("repositoryIdNotConfirmed");
            }

            // Interrogate the feature flag before believing a single node. A repository with Issues
            // switched off still answers the connection — with nothing in it — which is indistinguishable
            // from "this repository has no issues" and would tombstone the entire mirrored set. Only an
            // explicit `false` aborts: a null (field unselected, restricted, or undecodable) leaves the
            // decision to the emptiness guard rather than blocking every sweep.
            if (entity.featureFlagPath != null
                    && Boolean.FALSE.equals(readBooleanField(response, entity.featureFlagPath))) {
                return UpstreamListing.incomplete(UpstreamListing.FEATURE_DISABLED);
            }

            GHPageInfo pageInfo;
            List<Integer> pageNumbers;
            List<Long> pageIds;
            int pageTotalCount;
            try {
                if (entity == SweptEntity.ISSUE) {
                    GHIssueConnection connection = response.field(entity.field).toEntity(GHIssueConnection.class);
                    if (connection == null) {
                        return UpstreamListing.incomplete("nullConnection");
                    }
                    pageInfo = connection.getPageInfo();
                    pageTotalCount = connection.getTotalCount();
                    var nodes = Objects.requireNonNullElse(connection.getNodes(), List.<GHIssue>of()).stream()
                            .filter(Objects::nonNull)
                            .toList();
                    pageNumbers = nodes.stream().map(GHIssue::getNumber).toList();
                    pageIds = nodes.stream()
                            .map(GHIssue::getFullDatabaseId)
                            .filter(Objects::nonNull)
                            .map(BigInteger::longValueExact)
                            .toList();
                } else {
                    GHPullRequestConnection connection =
                            response.field(entity.field).toEntity(GHPullRequestConnection.class);
                    if (connection == null) {
                        return UpstreamListing.incomplete("nullConnection");
                    }
                    pageInfo = connection.getPageInfo();
                    pageTotalCount = connection.getTotalCount();
                    var nodes = Objects.requireNonNullElse(connection.getNodes(), List.<GHPullRequest>of()).stream()
                            .filter(Objects::nonNull)
                            .toList();
                    pageNumbers = nodes.stream().map(GHPullRequest::getNumber).toList();
                    pageIds = nodes.stream()
                            .map(GHPullRequest::getFullDatabaseId)
                            .filter(Objects::nonNull)
                            .map(BigInteger::longValueExact)
                            .toList();
                }
            } catch (RuntimeException e) {
                // Log the root cause, not just e.toString(): Spring wraps every decode failure in a
                // GraphQlClientException whose message is a bare "Cannot read field '<path>'" and
                // whose cause carries the only text that identifies the actual fault. Reporting the
                // wrapper alone would make a client-side Jackson error indistinguishable from an
                // upstream GraphQL error behind the fail-closed skip.
                log.warn(
                        "Deletion sweep decode failed: entity={}, repoName={}, page={}, message={}, cause={}",
                        entity.plural,
                        safeNameWithOwner,
                        pageCount,
                        e.toString(),
                        NestedExceptionUtils.getMostSpecificCause(e).toString());
                return UpstreamListing.incomplete("decodeFailed");
            }

            numbers.addAll(pageNumbers);
            ids.addAll(pageIds);
            reportedTotalCount = pageTotalCount;
            retryAttempt = 0;

            boolean hasNextPage = pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage());
            if (!hasNextPage) {
                break;
            }
            String endCursor = pageInfo.getEndCursor();
            if (endCursor == null) {
                // hasNextPage without a cursor: there is more and we cannot ask for it.
                return UpstreamListing.incomplete("missingCursor");
            }
            cursor = endCursor;
        }

        // The listing claims to be whole; make it prove it against the server's own count. This is the
        // check that catches a silent truncation, which is the one failure that looks exactly like a
        // small repository and would otherwise authorize deleting everything past the cut.
        if (reportedTotalCount >= 0 && numbers.size() != reportedTotalCount) {
            log.warn(
                    "Deletion sweep listing did not reconcile with upstream totalCount, deleting nothing: entity={},"
                            + " repoName={}, received={}, totalCount={}",
                    entity.plural,
                    safeNameWithOwner,
                    numbers.size(),
                    reportedTotalCount);
            return UpstreamListing.incomplete("totalCountMismatch");
        }

        return UpstreamListing.complete(numbers, ids);
    }

    /**
     * Reads a boolean scalar out of a response without letting a missing or undecodable field become an
     * exception. Returns {@code null} for "not answered" so callers can distinguish it from {@code false}
     * — the distinction matters, because only an explicit {@code false} is evidence of anything.
     */
    @Nullable
    private static Boolean readBooleanField(ClientGraphQlResponse response, String path) {
        try {
            ClientResponseField field = response.field(path);
            Object value = field == null ? null : field.getValue();
            return value instanceof Boolean bool ? bool : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean stops(@Nullable SyncExecutionHandle handle) {
        return handle != null && handle.stopsHere();
    }
}
