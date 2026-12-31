package de.tum.cit.aet.hephaestus.work.integrations.github.sync;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.rethrowIfStopped;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubDeletedIssues;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.ListedItemChanges;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.ListedItems;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.StoredItem;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigInteger;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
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

    /**
     * The connection maximum. Unlike the content queries — which pay ~59 points per page and so run
     * at 25 — a number-only page costs ~1 point regardless of size, so the largest legal page is
     * strictly cheapest: it minimises both round trips and total points for a given repository.
     */
    private static final int SWEEP_PAGE_SIZE = 100;

    private final IssueRepository issueRepository;
    private final GitHubDeletedIssues deletedIssues;
    private final RepositoryRepository repositoryRepository;
    private final SyncTargetProvider syncTargetProvider;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;
    private final Counter skippedSweeps;

    public GitHubDeletionSweepService(
            IssueRepository issueRepository,
            GitHubDeletedIssues deletedIssues,
            RepositoryRepository repositoryRepository,
            SyncTargetProvider syncTargetProvider,
            SourceWrites sourceWrites,
            GitHubReads reads,
            MeterRegistry meters) {
        this.issueRepository = issueRepository;
        this.deletedIssues = deletedIssues;
        this.repositoryRepository = repositoryRepository;
        this.syncTargetProvider = syncTargetProvider;
        this.sourceWrites = sourceWrites;
        this.reads = reads;
        // Registered at start, so that the first skipped sweep is an increase for the alert.
        this.skippedSweeps = Counter.builder(ScmMetrics.DELETION_SWEEPS_SKIPPED)
                .description(
                        "Deletion sweeps of one entity kind of one repository that deleted nothing for want of proof")
                .tag("provider", "github")
                .register(meters);
    }

    /** Which of the two entity classes a listing/diff pass is operating on. */
    private enum SweptEntity {
        ISSUE("issues", "GetRepositoryIssueNumbers", "repository.issues"),
        PULL_REQUEST("pull requests", "GetRepositoryPullRequestNumbers", "repository.pullRequests");

        private final String plural;
        private final String document;
        private final String field;

        SweptEntity(String plural, String document, String field) {
            this.plural = plural;
            this.document = document;
            this.field = field;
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

        var source = reads.begin(scopeId);
        SourceGrant grant = GitHubReads.writeGrant(source);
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

            UpstreamListing listing =
                    listUpstreamNumbers(source, parsed.get(), repository.getNativeId(), entity, handle);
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
                if (!expected && !Stop.CANCELLED.name().equals(listing.reason())) skippedSweeps.increment();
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

    /** Lists the numbers and IDs of one entity class. Only a list that reaches GitHub's own count is complete. */
    private UpstreamListing listUpstreamNumbers(
            Grant source,
            RepositoryOwnerAndName path,
            Long nativeId,
            SweptEntity entity,
            @Nullable SyncExecutionHandle handle) {
        var numbers = new HashSet<Integer>();
        var ids = new HashSet<Long>();
        var received = new AtomicInteger();
        var featureOff = new AtomicBoolean();
        var stop = reads.pages(
                source,
                ListQuery.nodes(entity.document, entity.field, ListedItem.class)
                        .of("repository.databaseId", nativeId)
                        .allCounted(),
                new Arguments(
                        Map.of("owner", path.owner(), "name", path.name()), Map.of(), new Page(SWEEP_PAGE_SIZE, false)),
                page -> {
                    // A repository with Issues switched off still answers the connection, with nothing in it. That
                    // looks
                    // like a repository without issues and would hide each stored one. Only an explicit false says so.
                    var feature = page.answer().path("repository").path("hasIssuesEnabled");
                    if (entity == SweptEntity.ISSUE && feature.isBoolean() && !feature.booleanValue()) {
                        featureOff.set(true);
                        return Stop.UNREADABLE;
                    }
                    for (var item : page.items()) {
                        numbers.add(item.number());
                        if (item.fullDatabaseId() != null)
                            ids.add(item.fullDatabaseId().longValueExact());
                    }
                    received.addAndGet(page.items().size());
                    return stops(handle) ? Stop.CANCELLED : null;
                });
        if (featureOff.get()) return UpstreamListing.incomplete(UpstreamListing.FEATURE_DISABLED);
        // An item listed twice hides one that was not listed at all.
        if (stop == null && numbers.size() != received.get()) stop = Stop.UNREADABLE;
        return stop == null ? UpstreamListing.complete(numbers, ids) : UpstreamListing.incomplete(stop.name());
    }

    private record ListedItem(int number, @Nullable BigInteger fullDatabaseId) {}

    private static boolean stops(@Nullable SyncExecutionHandle handle) {
        return handle != null && handle.stopsHere();
    }
}
