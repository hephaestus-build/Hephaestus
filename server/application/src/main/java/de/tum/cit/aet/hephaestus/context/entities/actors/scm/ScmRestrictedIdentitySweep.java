package de.tum.cit.aet.hephaestus.context.entities.actors.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolPersonRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.StillMatchingErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.PerOrganization;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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
@OwnerScope.StoredOwnerOperation
public class ScmRestrictedIdentitySweep implements RestrictedRowRepair, ScmPersonWriteListener {
    private static final Logger log = LoggerFactory.getLogger(ScmRestrictedIdentitySweep.class);
    private static final String PROFILE = "provider_user";
    /**
     * The stores of the people of an item event, each with the exported field that names the person. The sweep uses the
     * same predicates as the erasure request.
     */
    private static final Map<String, String> EVENT_PEOPLE = Map.of(
            "item_event",
            "actor_user_id",
            "item_event_on_behalf_of",
            "on_behalf_of_user_id",
            "item_event_change",
            "user_id");

    private static final RetryPolicy CONFLICTS = RetryPolicy.builder()
            .includes(ConcurrencyFailureException.class)
            .maxRetries(3)
            .delay(Duration.ofMillis(100))
            .jitter(Duration.ofMillis(50))
            .multiplier(2)
            .maxDelay(Duration.ofSeconds(1))
            .build();

    private final JdbcTemplate jdbc;
    private final List<ToolPersonRows> tools;
    private final Map<String, PersonDataContributor> stores = new LinkedHashMap<>();
    private final PersonDataRows rows;
    private final OwnerScope owners;
    private final ErasureRequestRows requests;
    private final TransactionTemplate transactions;
    private final RetryTemplate retries = new RetryTemplate(CONFLICTS);
    private final Clock clock;
    private final Counter reerased;
    private final ReentrantLock passes = new ReentrantLock();
    private final Set<Long> pending = ConcurrentHashMap.newKeySet();
    private final ExecutorService wakeups = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("scm-restricted-identity-sweep").factory());
    private final PerOrganization<Instant> lastSuccess;

    public ScmRestrictedIdentitySweep(
            JdbcTemplate jdbc,
            ScmPersonDataCatalog scmCatalog,
            @Qualifier("itemEventPersonDataCatalog") PersonDataCatalog.WorkStores itemEventCatalog,
            List<ToolPersonRows> tools,
            PersonDataRows rows,
            OwnerScope owners,
            ErasureRequestRows requests,
            PlatformTransactionManager transactions,
            MeterRegistry meters,
            Clock clock) {
        this.jdbc = jdbc;
        this.tools = tools;
        this.rows = rows;
        this.owners = owners;
        this.requests = requests;
        this.transactions = new TransactionTemplate(transactions);
        this.clock = clock;
        // Not every catalog: some of them depend on the SCM writers that notify this sweep, which would be a bean
        // cycle.
        // The people of an item and its events come after the rows of the tools that they were read from.
        Stream.concat(
                        tools.stream().flatMap(tool -> tool.stores().stream()),
                        Stream.<PersonDataCatalog>of(scmCatalog, itemEventCatalog)
                                .flatMap(catalog -> catalog.contributors().stream())
                                .filter(store ->
                                        store.store().equals(PROFILE) || EVENT_PEOPLE.containsKey(store.store())))
                .forEach(store -> {
                    if (stores.put(store.store(), store) != null)
                        throw new IllegalStateException("Two owners name the store " + store.store());
                });
        if (!stores.containsKey(PROFILE) || !stores.keySet().containsAll(EVENT_PEOPLE.keySet()))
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
        this.lastSuccess = new PerOrganization<>(clock::instant);
    }

    /** A pass that ends in one organization says nothing about the erased people of another one. */
    @Autowired
    public void registerLastSuccess(StoredGauges gauges, OrganizationJobs organizations) {
        gauges.read(
                        ScmMetrics.PERSON_DATA_RESTRICTED_SWEEP_LAST_SUCCESS,
                        () -> organizations.all().stream()
                                .map(organization -> organization.bind().call(lastSuccess::current))
                                .min(Comparator.naturalOrder())
                                .orElseGet(clock::instant))
                .gauge(
                        ScmMetrics.PERSON_DATA_RESTRICTED_SWEEP_LAST_SUCCESS,
                        "Seconds since the restricted-identity sweep last finished a pass in every organization",
                        Tags.empty(),
                        last -> Duration.between(last, clock.instant()).toMillis() / 1000.0);
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "${hephaestus.privacy.restricted-sweep.cron:0 */15 * * * *}")
    @SchedulerLock(name = "scmRestrictedIdentitySweep", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1S")
    public void scheduled() {
        passOrWarn();
    }

    /**
     * Writes in the same organization share a pending pass. A write during a pass starts another one.
     */
    @Override
    public void writeAdmitted() {
        var organization = OrganizationJobs.requireCurrent();
        if (!pending.add(organization.id())) return;
        try {
            wakeups.execute(() -> organization.bind().run(() -> {
                pending.remove(organization.id());
                passOrWarn();
            }));
        } catch (RejectedExecutionException stopping) {
            // The server is stopping: the schedule of the next server that runs repairs what this pass would have.
            pending.remove(organization.id());
        }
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
     * One pass over every erased identity whose rows show data again.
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
            var candidates = candidates(deferred);
            for (Candidate candidate : candidates) {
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

    private record Candidate(long userId, PersonIdentity identity, boolean profile) {
        PersonScope scope() {
            return new PersonScope(null, List.of(identity), List.of(userId));
        }
    }

    /**
     * Each user of an erased identity that shows data: a login other than its tombstone, a profile field, a
     * membership, an item link, an item's author or creator, or an item event that names it. The restrictions
     * come from core; {@code person_identity_erased} decides each row, as the triggers do. An Outline
     * restriction without a team names the person in each team.
     */
    private List<Candidate> candidates(AtomicInteger deferred) {
        Set<Long> restored = new HashSet<>();
        // The database binds the organization at transaction start, including for the first restriction query.
        var erased = Objects.requireNonNull(transactions.execute(status -> erased(restored)));
        EVENT_PEOPLE.forEach((store, field) ->
                restored.addAll(peopleOfEvents(store, field, withoutData(erased, restored), deferred)));
        return erased.stream()
                .filter(candidate -> candidate.profile() || restored.contains(candidate.userId()))
                .toList();
    }

    /** Each user of an erased identity. {@code restored} gets those whose rows in the tools show data. */
    private List<Candidate> erased(Set<Long> restored) {
        var people = requests.erased();
        if (people.isEmpty()) return List.of();
        owners.ofPerson(null, people);
        List<Candidate> erased = jdbc.query(
                """
                SELECT DISTINCT ON (u.id) u.id, e.server_id, e.provider_user_key, NULLIF(e.provider_team_id, ''),
                  (u.login IS DISTINCT FROM 'erased:' || u.id OR u.name IS NOT NULL OR u.email IS NOT NULL
                    OR COALESCE(u.avatar_url, '') <> '' OR COALESCE(u.html_url, '') <> '') AS profile
                FROM unnest(CAST(? AS bigint[]), CAST(? AS text[]), CAST(? AS text[]))
                  AS e(server_id, provider_user_key, provider_team_id)
                JOIN provider_user u ON u.server_id = e.server_id AND u.provider_user_key = e.provider_user_key
                  AND e.provider_team_id IN (u.provider_team_id, '')
                WHERE public.person_identity_erased(u.server_id, u.provider_user_key, u.provider_team_id)
                ORDER BY u.id, e.provider_team_id DESC
                """,
                (rs, row) -> new Candidate(
                        rs.getLong(1),
                        new PersonIdentity(rs.getLong(2), Objects.requireNonNull(rs.getString(3)), rs.getString(4)),
                        rs.getBoolean(5)),
                new SqlArrayValue(
                        "bigint", people.stream().map(PersonIdentity::serverId).toArray()),
                new SqlArrayValue(
                        "text", people.stream().map(PersonIdentity::subject).toArray()),
                new SqlArrayValue(
                        "text",
                        people.stream()
                                .map(person -> Objects.requireNonNullElse(person.teamId(), ""))
                                .toArray()));
        var unknown =
                withoutData(erased, Set.of()).stream().map(Candidate::userId).toList();
        if (!unknown.isEmpty()) tools.forEach(tool -> restored.addAll(tool.named(unknown)));
        return erased;
    }

    /** The candidates that nothing was found for yet. */
    private static List<Candidate> withoutData(List<Candidate> candidates, Set<Long> restored) {
        return candidates.stream()
                .filter(candidate -> !candidate.profile() && !restored.contains(candidate.userId()))
                .toList();
    }

    /**
     * Read the people through the same store as an erasure request. On a read failure, finish the other
     * repairs and fail this pass so the next pass reads them again. A failed read ends its transaction, so each store
     * has its own.
     */
    private Set<Long> peopleOfEvents(
            String storeName, String field, List<Candidate> candidates, AtomicInteger deferred) {
        if (candidates.isEmpty()) return Set.of();
        var store = PersonDataCatalog.Store.class.cast(Objects.requireNonNull(stores.get(storeName)));
        try {
            var scope = new PersonScope(
                    null, List.of(), candidates.stream().map(Candidate::userId).toList());
            return Objects.requireNonNull(transactions.execute(status -> {
                owners.ofPerson(
                        null, candidates.stream().map(Candidate::identity).toList());
                var selection = rows.select(store, scope);
                if (selection.rows().isEmpty()) return Set.<Long>of();
                // The export reads the selected rows by key: a row whose person was cleared since then names nobody.
                return rows.export(store, selection, scope).stream()
                        .map(row -> row.path(field))
                        .filter(JsonNode::isIntegralNumber)
                        .map(JsonNode::longValue)
                        .collect(Collectors.toUnmodifiableSet());
            }));
        } catch (RuntimeException failure) {
            log.atWarn()
                    .addKeyValue("event.name", "person_data.restricted_sweep.deferred")
                    .addKeyValue("person_data.store", storeName)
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
        for (String store : stores.keySet())
            if (!store.equals(PROFILE)) changed |= erase(store, candidate.userId(), scope, identity, deferred);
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
                owners.ofPerson(scope.accountId(), scope.identities());
                Set<PersonDataSelection.RowKey> held = Set.of();
                if (frozenFor != null) {
                    // A request's step holds its row only while it erases one store.
                    jdbc.execute("SET LOCAL lock_timeout = '30s'");
                    var request = requests.held(frozenFor);
                    if (request.everyRow()) return 0L;
                    held = request.frozen().getOrDefault(storeName, Set.of());
                }
                Set<PersonDataSelection.RowKey> frozenHere = held;
                var outside = new PersonDataSelection(rows.select(store, scope).rows().stream()
                        .filter(row -> !frozenHere.contains(row))
                        .toList());
                // Selected by person, erased by row key: the row must still name the person when it is erased.
                return rows.eraseStillMatching(StillMatchingErasure.class.cast(store), outside, scope);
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
                        FROM provider_user u WHERE u.id = ? FOR UPDATE
                        """, (rs, row) -> rs.getBoolean(1), userId).stream()
                .findFirst()
                .orElse(false);
    }
}
