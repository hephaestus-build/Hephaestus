package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.work.scm.privacy.RestrictedSweeps;
import de.tum.cit.aet.hephaestus.work.scm.privacy.ScmRestrictedIdentitySweep;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The restricted-identity sweep removes the SCM data that a provider sync stored again for an erased identity (#6185).
 * Rows are seeded before the restriction, as a write whose trigger read ran before the erasure committed lands them.
 *
 * <p>Each test runs a sweep over its own person. The application's sweep can run a pass at any time too, over the people
 * of every test.
 */
class ScmRestrictedIdentitySweepIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext beans;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    private long provider;

    @BeforeEach
    void gitHub() {
        provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
    }

    @ParameterizedTest
    @EnumSource(
            value = PersonDataRequest.State.class,
            names = {"ERASING", "FAILED"})
    void shouldRemoveALateMembershipWhileTheRequestKeepsItsFrozenRowsAndReceipts(PersonDataRequest.State state)
            throws Exception {
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long frozenOrganization = organization();
        long lateOrganization = organization();
        membership(frozenOrganization, userId);
        membership(lateOrganization, userId);
        var request = requestWithScope();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of(
                "user",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of("id", Long.toString(userId))))),
                "organization_membership",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "organization_id", Long.toString(frozenOrganization), "user_id", Long.toString(userId))))))));
        request.startErasure(null);
        if (state == PersonDataRequest.State.FAILED) request.fail("STORE_ERASURE_FAILED");
        requests.saveAndFlush(request);
        ErasureFixtures.pastTheOpenWrites(jdbc, request.getId());
        restrict(nativeId, request.getId());
        String receiptsBefore = receipts(request.getId());

        sweep(nativeId).repairAll();

        assertThat(memberships(lateOrganization, userId))
                .as("the late membership is removed")
                .isZero();
        assertThat(memberships(frozenOrganization, userId))
                .as("the frozen membership stays the request's")
                .isEqualTo(1L);
        assertThat(tombstoned(userId))
                .as("a profile is a redaction that the request counts by key, so the sweep repairs a frozen one too")
                .isTrue();
        assertThat(receipts(request.getId())).isEqualTo(receiptsBefore);
    }

    /**
     * The request has not selected the rows of the writes that were open at its admission yet (#6793). A stopped one
     * does so after a Resume.
     */
    @ParameterizedTest
    @EnumSource(
            value = PersonDataRequest.State.class,
            names = {"ERASING", "FAILED"})
    void shouldLeaveALateMembershipToARequestThatStillSelectsAgain(PersonDataRequest.State state) throws Exception {
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long lateOrganization = organization();
        membership(lateOrganization, userId);
        var request = requestWithScope();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of()));
        request.startErasure(null);
        if (state == PersonDataRequest.State.FAILED) request.fail(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        requests.saveAndFlush(request);
        restrict(nativeId, request.getId());

        sweep(nativeId).repairAll();

        assertThat(tombstoned(userId)).as("the profile is removed at once").isTrue();
        assertThat(memberships(lateOrganization, userId))
                .as("the request must find and count the late membership")
                .isEqualTo(1L);

        ErasureFixtures.pastTheOpenWrites(jdbc, request.getId());
        sweep(nativeId).repairAll();

        assertThat(memberships(lateOrganization, userId))
                .as("a row that comes after the selection is the sweep's")
                .isZero();
    }

    /** A store whose step recorded its receipt never runs again, so a frozen row restored after that step is repaired. */
    @Test
    void shouldRepairAFrozenRowRestoredAfterItsStoreCompletedAndLeaveAPendingStoresRows() throws Exception {
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long completedOrganization = organization();
        membership(completedOrganization, userId);
        long team = team();
        jdbc.update("INSERT INTO team_membership(team_id,user_id,role) VALUES (?,?,'MEMBER')", team, userId);
        long otherUser = restoredUser(nativeId());
        long otherOrganization = organization();
        membership(otherOrganization, otherUser);
        var request = requestWithScope();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of(
                "organization_membership",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "organization_id", Long.toString(completedOrganization), "user_id", Long.toString(userId))))),
                "team_membership",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                        Map.of("team_id", Long.toString(team), "user_id", Long.toString(userId))))))));
        request.startErasure(null);
        request.fail("STORE_ERASURE_FAILED");
        // The organization store's step ran and recorded its receipt; a racing sync restored the row afterwards.
        request.setCompletedJson(mapper.writeValueAsString(
                Map.of("organization_membership", new PersonDataStoreReceipt(1, Instant.now(), null))));
        requests.saveAndFlush(request);
        ErasureFixtures.pastTheOpenWrites(jdbc, request.getId());
        restrict(nativeId, request.getId());
        String receiptsBefore = receipts(request.getId());

        sweep(nativeId).repairAll();

        assertThat(memberships(completedOrganization, userId))
                .as("a resumed pass skips the completed store, so the sweep repairs its restored row")
                .isZero();
        assertThat(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM team_membership WHERE team_id=? AND user_id=?",
                        Long.class,
                        team,
                        userId)))
                .as("the frozen row of a store that has not run yet stays the request's")
                .isEqualTo(1L);
        assertThat(memberships(otherOrganization, otherUser))
                .as("another person's row stays")
                .isEqualTo(1L);
        assertThat(receipts(request.getId()))
                .as("the receipts stay as the request wrote them")
                .isEqualTo(receiptsBefore);
    }

    private long team() {
        long id = nativeId();
        new SchemaRowSeeder(jdbc)
                .insert(
                        "team",
                        Map.of(
                                "id",
                                id,
                                "provider_id",
                                provider,
                                "native_id",
                                id,
                                "organization_id",
                                organization(),
                                "name",
                                "sweep-team",
                                "slug",
                                "sweep-team-" + id,
                                "privacy",
                                "VISIBLE"));
        return id;
    }

    /** A Resume that freezes a late edge while a pass runs keeps it: the pass reads the frozen rows under its lock. */
    @Test
    void shouldLeaveAnEdgeThatAResumeFreezesWhileThePassRuns() throws Exception {
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long lateOrganization = organization();
        membership(lateOrganization, userId);
        var request = requestWithScope();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of()));
        request.startErasure(null);
        request.fail("STORE_ERASURE_FAILED");
        requests.saveAndFlush(request);
        UUID requestId = Objects.requireNonNull(request.getId());
        ErasureFixtures.pastTheOpenWrites(jdbc, requestId);
        String frozen = mapper.writeValueAsString(Map.of(
                "organization_membership",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "organization_id", Long.toString(lateOrganization), "user_id", Long.toString(userId)))))));
        var resumed = new CountDownLatch(1);
        var resumePid = new AtomicInteger();
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            // A Resume holds the request's row while it rebuilds the selection, and freezes the late edge.
            var resume = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject(
                        "SELECT id FROM person_data_request WHERE id=? FOR NO KEY UPDATE", UUID.class, requestId);
                jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", frozen, requestId);
                resumePid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                resumed.countDown();
                try {
                    if (!release.await(30, TimeUnit.SECONDS))
                        throw new IllegalStateException("The pass did not reach the request");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(resumed.await(30, TimeUnit.SECONDS)).isTrue();
            // Only now, so that a pass of the application's sweep waits for the Resume as well.
            restrict(nativeId, requestId);
            var pass = executor.submit(() -> sweep(nativeId).repairAll());
            // Released only once the pass waits for the request, or has already acted without it.
            await().atMost(Duration.ofSeconds(30)).until(() -> pass.isDone() || waitsFor(resumePid.get()));
            release.countDown();
            resume.get(30, TimeUnit.SECONDS);
            pass.get(30, TimeUnit.SECONDS);
        }

        assertThat(memberships(lateOrganization, userId))
                .as("the edge that the Resume froze stays the request's")
                .isEqualTo(1L);
    }

    /** Whether a session waits for a lock that this test's Resume session holds. */
    private boolean waitsFor(int holderPid) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT count(*) > 0 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                Boolean.class,
                holderPid));
    }

    @Test
    void shouldTombstoneABrandNewRestoredMirrorRowAndRemoveItsMembership() {
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long organization = organization();
        membership(organization, userId);
        restrict(nativeId, null);

        sweep(nativeId).repairAll();

        assertThat(tombstoned(userId)).isTrue();
        assertThat(memberships(organization, userId)).isZero();
    }

    @Test
    void shouldChangeNothingOnASecondPass() {
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long organization = organization();
        membership(organization, userId);
        restrict(nativeId, null);
        sweep(nativeId).repairAll();
        String version = xmin(userId);

        sweep(nativeId).repairAll();

        assertThat(xmin(userId)).as("the second pass writes no row version").isEqualTo(version);
        assertThat(tombstoned(userId)).isTrue();
        assertThat(memberships(organization, userId)).isZero();
    }

    @Test
    void shouldCountRepairedIdentitiesAndResetTheAgeOfTheLastPass() {
        var clock = MutableClock.atFixedInstant();
        var meters = new SimpleMeterRegistry();
        long nativeId = nativeId();
        var counted = sweep(nativeId, meters, clock);
        assertThat(age(meters)).isZero();
        clock.advance(Duration.ofMinutes(20));
        assertThat(age(meters)).isEqualTo(1200.0);
        long userId = restoredUser(nativeId);

        int repaired;
        try (var _ = RestrictedSweeps.pause(beans)) {
            restrict(nativeId, null);
            repaired = counted.repairAll();
        }

        assertThat(tombstoned(userId)).isTrue();
        assertThat(repaired).isEqualTo(1);
        assertThat(meters.get(ScmMetrics.PERSON_DATA_REERASED).counter().count())
                .isEqualTo(1.0);
        assertThat(age(meters)).as("a finished pass resets the age").isZero();
    }

    @Test
    void shouldFailAPassThatLeftAStoreUnrepairedAndKeepTheAgeOfTheLastFinishedPass() {
        var clock = MutableClock.atFixedInstant();
        var meters = new SimpleMeterRegistry();
        long nativeId = nativeId();
        var counted = sweep(nativeId, meters, clock);
        long userId = restoredUser(nativeId);
        long organization = organization();
        membership(organization, userId);
        clock.advance(Duration.ofMinutes(20));

        try (var _ = RowTrigger.refusing("organization_membership", "DELETE", "OLD.user_id = " + userId)) {
            restrict(nativeId, null);
            assertThatThrownBy(counted::repairAll)
                    .as("a pass that left a store unrepaired fails")
                    .isInstanceOf(IllegalStateException.class);
            // Asserted while the store still refuses: the application's own sweep can run a pass at any time.
            assertThat(memberships(organization, userId))
                    .as("the refused store waits for the next pass")
                    .isEqualTo(1L);
        }
        assertThat(tombstoned(userId))
                .as("the pass still repairs the other stores")
                .isTrue();
        assertThat(age(meters)).as("only a finished pass resets the age").isEqualTo(1200.0);

        counted.repairAll();

        assertThat(memberships(organization, userId)).isZero();
        assertThat(age(meters)).isZero();
    }

    private ScmRestrictedIdentitySweep sweep(long nativeId) {
        return RestrictedSweeps.of(beans, provider, Long.toString(nativeId));
    }

    private ScmRestrictedIdentitySweep sweep(long nativeId, SimpleMeterRegistry meters, MutableClock clock) {
        return RestrictedSweeps.of(beans, provider, Long.toString(nativeId), meters, clock);
    }

    private static double age(SimpleMeterRegistry meters) {
        return meters.get(ScmMetrics.PERSON_DATA_RESTRICTED_SWEEP_LAST_SUCCESS)
                .gauge()
                .value();
    }

    /** An export of any test reads the scope of every active request, so this one has a scope, as in the product. */
    private PersonDataRequest requestWithScope() {
        var request = new PersonDataRequest();
        request.setScopeJson(mapper.writeValueAsString(new PersonScope(null, List.of(), List.of())));
        return request;
    }

    /** A mirror row that holds the person's profile again. */
    private long restoredUser(long nativeId) {
        String login = "restored-" + nativeId;
        return Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO "user"(native_id,provider_id,login,name,email,avatar_url,html_url,type)
                VALUES (?,?,?,'Restored Person','restored@example.com','https://avatars.example.com/r',?,'USER')
                RETURNING id
                """, Long.class, nativeId, provider, login, "https://github.com/" + login));
    }

    private long organization() {
        var organization = new Organization();
        long nativeId = nativeId();
        organization.setNativeId(nativeId);
        organization.setLogin("sweep-org-" + nativeId);
        organization.setName("Sweep Org");
        organization.setAvatarUrl("");
        organization.setHtmlUrl("https://github.com/sweep-org-" + nativeId);
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization.setProviderId(provider);
        return Objects.requireNonNull(organizations.saveAndFlush(organization).getId());
    }

    private void membership(long organization, long userId) {
        jdbc.update(
                "INSERT INTO organization_membership(organization_id,user_id,role) VALUES (?,?,'MEMBER')",
                organization,
                userId);
    }

    private void restrict(long nativeId, @Nullable UUID request) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind,active_request_id)"
                        + " VALUES (?,?,?,'','ERASED',?)",
                UUID.randomUUID(),
                provider,
                Long.toString(nativeId),
                request);
    }

    private long memberships(long organization, long userId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM organization_membership WHERE organization_id=? AND user_id=?",
                Long.class,
                organization,
                userId));
    }

    private boolean tombstoned(long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL AND avatar_url='' AND html_url=''
                FROM "user" WHERE id=?
                """, Boolean.class, userId));
    }

    private String xmin(long userId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT xmin::text FROM \"user\" WHERE id=?", String.class, userId));
    }

    private String receipts(UUID request) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT concat_ws('|',state,completed_json,selections_json) FROM person_data_request WHERE id=?",
                String.class,
                request));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    }
}
