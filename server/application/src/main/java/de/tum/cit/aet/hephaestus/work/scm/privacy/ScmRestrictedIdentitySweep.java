package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ScmPersonWriteListener;
import de.tum.cit.aet.hephaestus.work.scm.metrics.ScmMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Removes the SCM data that a provider sync stored again for an erased identity (#6185). The database triggers keep
 * every write that starts after an erasure commits from storing the person's profile, memberships, item links (#6188)
 * or authored item text (#6208). A write whose trigger ran before the erasure committed can still land: a late
 * membership, item link or item author of an existing user, or a new mirror row that the erasure did not freeze. This
 * sweep removes it with the erasure's own stores when a pass sees it.
 *
 * <p>An erased identity's rows that an ERASING or FAILED request froze stay that request's to erase, so its receipts
 * stay true. A request that has not selected the person's data again yet does not know the rows of the writes that were
 * open at its admission (#6793). Until that selection, the sweep leaves every membership, item link and authored item
 * of the identity, so that the request finds and counts them. A request that stopped before it keeps them until an
 * administrator resumes it, as it keeps its frozen rows. The profile, which names the person, is removed at once. A
 * left row is not a failed pass. After that selection, the sweep repairs every row that the request did not freeze,
 * also while the request runs or stopped.
 *
 * <p>The profile and each membership store are repaired in separate short transactions: no transaction holds a user row
 * and a membership row together. A store that cannot be repaired waits for the next pass, and the pass that left it
 * fails: only a finished pass resets the age that the stale alert reads, and erasure recovery keeps access closed.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Erasure restrictions are instance-wide: the sweep repairs every workspace's mirror rows")
public class ScmRestrictedIdentitySweep implements RestrictedRowRepair, ScmPersonWriteListener {
    private static final Logger log = LoggerFactory.getLogger(ScmRestrictedIdentitySweep.class);
    static final String PROFILE = "user";
    private static final Pattern NATIVE_ID = Pattern.compile("[0-9]{1,19}");
    static final List<String> MEMBERSHIPS =
            List.of("organization_membership", "team_membership", "team_inherited_member", "repository_collaborator");
    /** The item event actor store. The sweep uses the same predicate as the erasure request. */
    static final String ACTOR = "item_event";
    /** The stores that link a person to an item: assignee, reviewer, merger, closer, requester, thread resolver, person of an item and actor (#6188). */
    static final List<String> LINKS = List.of(
            "issue_assignee",
            "pull_request_requested_reviewers",
            "issue_merger",
            "issue_closer",
            "requested_reviewer_requester",
            "requested_team_requester",
            "pull_request_review_thread",
            "item_person",
            ACTOR);
    /**
     * The stores of an item's authored text: issue and pull request, milestone, comment, review and review comment. A
     * write whose trigger ran before the erasure committed can still store the person as author (#6208).
     */
    static final List<String> AUTHORS =
            List.of("issue", "milestone", "issue_comment", "pull_request_review", "pull_request_review_comment");

    private static final RetryPolicy CONFLICTS = RetryPolicy.builder()
            .includes(ConcurrencyFailureException.class)
            .maxRetries(3)
            .delay(Duration.ofMillis(100))
            .jitter(Duration.ofMillis(50))
            .multiplier(2)
            .maxDelay(Duration.ofSeconds(1))
            .build();

    private final JdbcTemplate jdbc;
    private final Map<String, PersonDataContributor> stores;
    private final ErasureRequestRows requests;
    private final TransactionTemplate transactions;
    private final RetryTemplate retries = new RetryTemplate(CONFLICTS);
    private final Clock clock;
    private final Counter reerased;
    private final ReentrantLock passes = new ReentrantLock();
    private final AtomicBoolean pending = new AtomicBoolean();
    private final ExecutorService wakeups = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("scm-restricted-identity-sweep").factory());
    private final AtomicReference<Instant> lastSuccess;

    public ScmRestrictedIdentitySweep(
            JdbcTemplate jdbc,
            ScmPersonDataCatalog scmCatalog,
            ItemEventPersonDataCatalog itemEventCatalog,
            ErasureRequestRows requests,
            PlatformTransactionManager transactions,
            MeterRegistry meters,
            Clock clock) {
        this.jdbc = jdbc;
        this.requests = requests;
        this.transactions = new TransactionTemplate(transactions);
        this.clock = clock;
        // Only the two catalogs that own the repaired stores: some other catalogs depend on the SCM writers that notify
        // this sweep, so taking every catalog would make a bean cycle.
        this.stores = Stream.<PersonDataCatalog>of(scmCatalog, itemEventCatalog)
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(store -> store.store().equals(PROFILE)
                        || MEMBERSHIPS.contains(store.store())
                        || LINKS.contains(store.store())
                        || AUTHORS.contains(store.store()))
                .collect(Collectors.toUnmodifiableMap(PersonDataContributor::store, Function.identity()));
        if (stores.size() != 1 + MEMBERSHIPS.size() + LINKS.size() + AUTHORS.size())
            throw new IllegalStateException("A catalog lacks a store that the restricted-identity sweep repairs");
        if (!stores.values().stream().allMatch(StillMatchingErasure.class::isInstance))
            throw new IllegalStateException(
                    "A store that the restricted-identity sweep repairs is not a plain store that rechecks its rows");
        this.reerased = Counter.builder(ScmMetrics.PERSON_DATA_REERASED)
                .description(
                        "Erased identities whose restored SCM profile, memberships, item links or item text the sweep"
                                + " removed")
                .register(meters);
        // A replica that just started has not failed a pass; the alert compares the freshest replica.
        this.lastSuccess = new AtomicReference<>(clock.instant());
        Gauge.builder(
                        ScmMetrics.PERSON_DATA_RESTRICTED_SWEEP_LAST_SUCCESS,
                        lastSuccess,
                        last -> Duration.between(last.get(), clock.instant()).toMillis() / 1000.0)
                .description("Seconds since the restricted-identity sweep last finished a pass")
                .register(meters);
    }

    @Scheduled(cron = "${hephaestus.privacy.restricted-sweep.cron:0 */15 * * * *}")
    @SchedulerLock(name = "scmRestrictedIdentitySweep", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1S")
    public void scheduled() {
        passOrWarn();
    }

    /**
     * Runs one pass soon after a writer's transaction commits. Writes that commit while a pass is pending share it, and
     * one that commits during a pass gets the next.
     */
    @Override
    public void writeAdmitted() {
        if (!pending.compareAndSet(false, true)) return;
        try {
            wakeups.execute(this::runPending);
        } catch (RejectedExecutionException stopping) {
            // The server is stopping: the schedule of the next server that runs repairs what this pass would have.
            pending.set(false);
        }
    }

    private void runPending() {
        pending.set(false);
        passOrWarn();
    }

    private void passOrWarn() {
        try {
            repairAll();
        } catch (RuntimeException failure) {
            // The next pass repairs what this one could not; the age gauge reports passes that keep failing.
            log.atWarn()
                    .addKeyValue("event.name", "person_data.restricted_sweep.failed")
                    .addKeyValue("error.type", failure.getClass().getSimpleName())
                    .log("Restricted-identity sweep pass failed");
        }
    }

    @PreDestroy
    void stop() {
        wakeups.shutdownNow();
    }

    /**
     * One pass over every erased GitHub or GitLab identity whose rows show data again.
     *
     * @throws IllegalStateException when the pass left a store unrepaired; it still repaired every other store
     */
    @Override
    public int repairAll() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("The restricted-identity sweep runs its own short transactions");
        passes.lock();
        try {
            int repaired = 0;
            var deferred = new AtomicInteger();
            for (Candidate candidate : candidates(deferred)) {
                if (repair(candidate, deferred)) repaired++;
            }
            reerased.increment(repaired);
            if (repaired > 0)
                log.atInfo()
                        .addKeyValue("event.name", "person_data.restricted_sweep.repaired")
                        .addKeyValue("person_data.identities", repaired)
                        .log("Removed SCM data that a sync stored again for erased identities");
            if (deferred.get() > 0)
                throw new IllegalStateException(
                        "The restricted-identity sweep left " + deferred.get() + " store repairs for the next pass");
            lastSuccess.set(clock.instant());
            return repaired;
        } finally {
            passes.unlock();
        }
    }

    private record Candidate(long userId, long providerId, long nativeId, boolean profile, boolean mirrorData) {
        PersonScope scope() {
            return new PersonScope(null, List.of(identity()), List.of(userId));
        }

        PersonIdentity identity() {
            return new PersonIdentity(providerId, Long.toString(nativeId), null);
        }
    }

    /**
     * Each mirror row of an erased identity that shows data: a login other than its tombstone, a profile field, a
     * membership, an item link, an item's author or creator, or an item event that names it as actor. The restrictions
     * come from core; {@code person_identity_erased} decides each row, as the triggers do. A subject names a mirror row
     * only when it is a native ID: decimal digits that fit a {@code bigint}.
     */
    private List<Candidate> candidates(AtomicInteger deferred) {
        var providers = new ArrayList<Long>();
        var nativeIds = new ArrayList<Long>();
        for (PersonIdentity identity : requests.erasedWithoutTeam()) {
            if (!NATIVE_ID.matcher(identity.subject()).matches()) continue;
            try {
                nativeIds.add(Long.parseLong(identity.subject()));
                providers.add(identity.providerId());
            } catch (NumberFormatException beyondBigint) {
                // A subject longer than any bigint names no mirror row.
            }
        }
        if (providers.isEmpty()) return List.of();
        List<Candidate> erased = jdbc.query(
                """
                SELECT DISTINCT u.id, u.provider_id, u.native_id,
                  (u.login IS DISTINCT FROM 'erased:' || u.id OR u.name IS NOT NULL OR u.email IS NOT NULL
                    OR COALESCE(u.avatar_url, '') <> '' OR COALESCE(u.html_url, '') <> '') AS profile,
                  ((u.login IS DISTINCT FROM 'erased:' || u.id OR u.name IS NOT NULL OR u.email IS NOT NULL
                        OR COALESCE(u.avatar_url, '') <> '' OR COALESCE(u.html_url, '') <> '')
                    OR EXISTS (SELECT 1 FROM organization_membership m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM team_inherited_member m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM team_membership m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM repository_collaborator m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue_assignee m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM item_person m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_requested_reviewers m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue m WHERE m.merged_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue m WHERE m.closed_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_requested_reviewers m WHERE m.requested_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_requested_team m WHERE m.requested_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_review_thread m WHERE m.resolved_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM milestone m WHERE m.creator_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue_comment m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_review m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_review_comment m WHERE m.author_id = u.id)) AS mirror_data
                FROM unnest(CAST(? AS bigint[]), CAST(? AS bigint[])) AS e(provider_id, native_id)
                JOIN "user" u ON u.provider_id = e.provider_id AND u.native_id = e.native_id
                WHERE public.person_identity_erased(u.provider_id, u.native_id::text, '')
                ORDER BY u.id
                """,
                (rs, row) ->
                        new Candidate(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getBoolean(4), rs.getBoolean(5)),
                new SqlArrayValue("bigint", providers.toArray()),
                new SqlArrayValue("bigint", nativeIds.toArray()));
        Set<Long> actors = actors(
                erased.stream()
                        .filter(candidate -> !candidate.mirrorData())
                        .map(Candidate::userId)
                        .toList(),
                deferred);
        return erased.stream()
                .filter(candidate -> candidate.mirrorData() || actors.contains(candidate.userId()))
                .toList();
    }

    /**
     * Read all actors through the same store as an erasure request. On a read failure, finish the other
     * repairs and fail this pass so the next pass reads the actors again.
     */
    private Set<Long> actors(List<Long> userIds, AtomicInteger deferred) {
        if (userIds.isEmpty()) return Set.of();
        var store = PersonDataCatalog.Store.class.cast(Objects.requireNonNull(stores.get(ACTOR)));
        try {
            var scope = new PersonScope(null, List.of(), userIds);
            var selection = store.select(scope);
            if (selection.rows().isEmpty()) return Set.of();
            // The export reads the selected rows by key: a row whose actor was cleared since then names nobody.
            return store.export(selection, scope).stream()
                    .map(row -> row.path("actor_user_id"))
                    .filter(JsonNode::isIntegralNumber)
                    .map(JsonNode::longValue)
                    .collect(Collectors.toUnmodifiableSet());
        } catch (RuntimeException failure) {
            log.atWarn()
                    .addKeyValue("event.name", "person_data.restricted_sweep.deferred")
                    .addKeyValue("person_data.store", ACTOR)
                    .addKeyValue("error.type", failure.getClass().getSimpleName())
                    .log("Left a restricted identity's rows for the next sweep pass");
            deferred.incrementAndGet();
            return Set.of();
        }
    }

    /** Whether a committed transaction changed one of the candidate's rows; counts each store it left unrepaired. */
    private boolean repair(Candidate candidate, AtomicInteger deferred) {
        var identity = candidate.identity();
        var scope = candidate.scope();
        // The profile is a redaction, which a request's step counts by key whatever the row holds: repairing a frozen
        // profile leaves the request's receipt true, so the sweep repairs it too.
        boolean changed = candidate.profile() && erase(PROFILE, candidate.userId(), scope, null, deferred);
        for (String store : MEMBERSHIPS) changed |= erase(store, candidate.userId(), scope, identity, deferred);
        for (String store : LINKS) changed |= erase(store, candidate.userId(), scope, identity, deferred);
        for (String store : AUTHORS) changed |= erase(store, candidate.userId(), scope, identity, deferred);
        return changed;
    }

    /**
     * Erases the store's rows of the candidate in one short transaction. A deleted row would be missing from the step of
     * the request that froze it, so for a {@code frozenFor} identity the rows that an unfinished request holds stay. They
     * are read inside this transaction while it holds the requests' rows, so no Resume and no pass of the request can
     * select a row between the read and the delete. A lock conflict retries this transaction; a pass that still cannot
     * repair it counts it as deferred for the next pass.
     */
    private boolean erase(
            String storeName,
            long userId,
            PersonScope scope,
            @Nullable PersonIdentity frozenFor,
            AtomicInteger deferred) {
        PersonDataContributor store = Objects.requireNonNull(stores.get(storeName));
        try {
            long erased = retries.invoke(() -> Objects.requireNonNull(transactions.execute(status -> {
                if (storeName.equals(PROFILE) && !profileShowsData(userId)) return 0L;
                Set<PersonDataSelection.RowKey> held = Set.of();
                if (frozenFor != null) {
                    // A request's step holds its row only while it erases one store.
                    jdbc.execute("SET LOCAL lock_timeout = '30s'");
                    var request = requests.held(frozenFor);
                    if (request.everyRow()) return 0L;
                    held = request.frozen().getOrDefault(storeName, Set.of());
                }
                Set<PersonDataSelection.RowKey> frozenHere = held;
                var outside = new PersonDataSelection(store.select(scope).rows().stream()
                        .filter(row -> !frozenHere.contains(row))
                        .toList());
                // Selected by person, erased by row key: the row must still name the person when it is erased.
                return StillMatchingErasure.class.cast(store).eraseStillMatching(outside, scope);
            })));
            return erased > 0;
        } catch (RuntimeException failure) {
            log.atWarn()
                    .addKeyValue("event.name", "person_data.restricted_sweep.deferred")
                    .addKeyValue("person_data.store", storeName)
                    .addKeyValue("error.type", failure.getClass().getSimpleName())
                    .log("Left a restricted identity's rows for the next sweep pass");
            deferred.incrementAndGet();
            return false;
        }
    }

    /** Locks the user row and reads whether it still shows data, so a pass that finds it clean changes nothing. */
    private boolean profileShowsData(long userId) {
        return jdbc.query("""
                        SELECT u.login IS DISTINCT FROM 'erased:' || u.id OR u.name IS NOT NULL OR u.email IS NOT NULL
                          OR COALESCE(u.avatar_url, '') <> '' OR COALESCE(u.html_url, '') <> ''
                        FROM "user" u WHERE u.id = ? FOR UPDATE
                        """, (rs, row) -> rs.getBoolean(1), userId).stream()
                .findFirst()
                .orElse(false);
    }
}
