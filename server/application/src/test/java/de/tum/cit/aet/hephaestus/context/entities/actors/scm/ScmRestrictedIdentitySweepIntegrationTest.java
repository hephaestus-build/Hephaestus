package de.tum.cit.aet.hephaestus.context.entities.actors.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.StoredPersonDataRequest;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolPersonRows;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RefusingTrigger;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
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
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The restricted-identity sweep removes the SCM data that a provider sync stored again for an erased identity (#6185).
 * Rows are seeded before the restriction, as a write whose trigger read ran before the erasure committed lands them.
 */
class ScmRestrictedIdentitySweepIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ScmRestrictedIdentitySweep sweep;

    @Autowired
    private List<ToolPersonRows> tools;

    @Autowired
    private ScmPersonDataCatalog catalog;

    @Autowired
    @Qualifier("itemEventPersonDataCatalog")
    private PersonDataCatalog.WorkStores itemEventCatalog;

    @Autowired
    private ErasureRequestRows requestRows;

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
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PersonDataRows personRows;

    @Autowired
    private OwnerScope owners;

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
        var request = new StoredPersonDataRequest();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of(
                "provider_user",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of("id", Long.toString(userId))))),
                "github.organization_member",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "organization_id", Long.toString(frozenOrganization), "user_id", Long.toString(userId))))))));
        request.startErasure(null);
        if (state == PersonDataRequest.State.FAILED) request.fail("STORE_ERASURE_FAILED");
        requests.saveAndFlush(request);
        ErasureFixtures.pastTheOpenWrites(fixtureRows, request.getId());
        restrict(nativeId, request.getId());
        String receiptsBefore = receipts(request.getId());

        sweep.repairAll();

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
        var request = new StoredPersonDataRequest();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of()));
        request.startErasure(null);
        if (state == PersonDataRequest.State.FAILED) request.fail(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        requests.saveAndFlush(request);
        restrict(nativeId, request.getId());

        sweep.repairAll();

        assertThat(tombstoned(userId)).as("the profile is removed at once").isTrue();
        assertThat(memberships(lateOrganization, userId))
                .as("the request must find and count the late membership")
                .isEqualTo(1L);

        ErasureFixtures.pastTheOpenWrites(fixtureRows, request.getId());
        sweep.repairAll();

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
        fixtureRows.update("INSERT INTO github.team_member(team_id,user_id,role) VALUES (?,?,'MEMBER')", team, userId);
        long otherUser = restoredUser(nativeId());
        long otherOrganization = organization();
        membership(otherOrganization, otherUser);
        var request = new StoredPersonDataRequest();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of(
                "github.organization_member",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "organization_id", Long.toString(completedOrganization), "user_id", Long.toString(userId))))),
                "github.team_member",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                        Map.of("team_id", Long.toString(team), "user_id", Long.toString(userId))))))));
        request.startErasure(null);
        request.fail("STORE_ERASURE_FAILED");
        // The organization store's step ran and recorded its receipt; a racing sync restored the row afterwards.
        request.setCompletedJson(mapper.writeValueAsString(
                Map.of("github.organization_member", new PersonDataStoreReceipt(1, Instant.now(), null))));
        requests.saveAndFlush(request);
        ErasureFixtures.pastTheOpenWrites(fixtureRows, request.getId());
        restrict(nativeId, request.getId());
        String receiptsBefore = receipts(request.getId());

        sweep.repairAll();

        assertThat(memberships(completedOrganization, userId))
                .as("a resumed pass skips the completed store, so the sweep repairs its restored row")
                .isZero();
        assertThat(Objects.requireNonNull(fixtureRows.queryForObject(
                        "SELECT count(*) FROM github.team_member WHERE team_id=? AND user_id=?",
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
        new SchemaRowSeeder(fixtureRows)
                .insert(
                        "github.team",
                        Map.of(
                                "id",
                                id,
                                "server_id",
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
        var request = new StoredPersonDataRequest();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of()));
        request.startErasure(null);
        request.fail("STORE_ERASURE_FAILED");
        requests.saveAndFlush(request);
        UUID requestId = Objects.requireNonNull(request.getId());
        ErasureFixtures.pastTheOpenWrites(fixtureRows, requestId);
        restrict(nativeId, requestId);
        String frozen = mapper.writeValueAsString(Map.of(
                "github.organization_member",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "organization_id", Long.toString(lateOrganization), "user_id", Long.toString(userId)))))));
        var resumed = new CountDownLatch(1);
        var resumePid = new AtomicInteger();
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            // A Resume holds the request's row while it rebuilds the selection, and freezes the late edge.
            var resume = executor.submit(OrganizationJobs.capture(() -> new TransactionTemplate(transactions)
                    .executeWithoutResult(status -> {
                        fixtureRows.queryForObject(
                                "SELECT id FROM person_data_request WHERE id=? FOR UPDATE", UUID.class, requestId);
                        fixtureRows.update(
                                "UPDATE person_data_request SET selections_json=? WHERE id=?", frozen, requestId);
                        resumePid.set(Objects.requireNonNull(
                                fixtureRows.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        resumed.countDown();
                        try {
                            if (!release.await(30, TimeUnit.SECONDS))
                                throw new IllegalStateException("The pass did not reach the request");
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    })));
            assertThat(resumed.await(30, TimeUnit.SECONDS)).isTrue();
            var pass = executor.submit(OrganizationJobs.captureCall(() -> sweep.repairAll()));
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
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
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
        long team = team();
        String insert = "INSERT INTO github.team_member(team_id,user_id,role) VALUES (?,?,'MEMBER')";
        assertThat(fixtureRows.update(insert, team, userId)).isOne();
        restrict(nativeId, null);

        sweep.repairAll();

        assertThat(fixtureRows.queryForList(
                        "SELECT user_id FROM github.team_member WHERE team_id=? AND user_id=?",
                        Long.class,
                        team,
                        userId))
                .isEmpty();
        assertThat(fixtureRows.update(insert, team, userId)).isZero();
        assertThat(tombstoned(userId)).isTrue();
        assertThat(memberships(organization, userId)).isZero();
    }

    /** A restriction without a team covers an Outline person in each team. A Slack person belongs to one team. */
    @Test
    void shouldTombstoneTheRestoredRowsOfPeopleWithoutANumber() {
        long outline = server(IdentityProviderType.OUTLINE, "https://" + UUID.randomUUID() + ".example.com");
        long slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .map(server -> Objects.requireNonNull(server.getId()))
                .orElseGet(() -> server(IdentityProviderType.SLACK, "https://slack.com"));
        String subject = UUID.randomUUID().toString();
        long writer = restoredPerson(outline, subject, "team");
        long member = restoredPerson(slack, subject, "T1");
        long otherTeam = restoredPerson(slack, subject, "T2");
        restrict(outline, subject, "", null);
        restrict(slack, subject, "T1", null);

        sweep.repairAll();

        assertThat(tombstoned(writer)).isTrue();
        assertThat(tombstoned(member)).isTrue();
        assertThat(tombstoned(otherTeam)).as("another person").isFalse();
    }

    @Test
    void shouldChangeNothingOnASecondPass() {
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long organization = organization();
        membership(organization, userId);
        restrict(nativeId, null);
        sweep.repairAll();
        String version = xmin(userId);

        sweep.repairAll();

        assertThat(xmin(userId)).as("the second pass writes no row version").isEqualTo(version);
        assertThat(tombstoned(userId)).isTrue();
        assertThat(memberships(organization, userId)).isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldCountRepairedIdentitiesAndResetTheAgeOfTheLastPass() {
        var clock = MutableClock.atFixedInstant();
        var meters = new SimpleMeterRegistry();
        var counted = new ScmRestrictedIdentitySweep(
                jdbc, catalog, itemEventCatalog, tools, personRows, owners, requestRows, transactions, meters, clock);
        var gauges = GaugeFixtures.stored(meters, fixtureSql.first());
        counted.registerLastSuccess(gauges, GaugeFixtures.organizations(fixtureSql.first()));
        gauges.sample();
        assertThat(age(meters, gauges)).isZero();
        clock.advance(Duration.ofMinutes(20));
        assertThat(age(meters, gauges)).isEqualTo(1200.0);
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        restrict(nativeId, null);

        int repaired = pass(counted);

        assertThat(tombstoned(userId)).isTrue();
        assertThat(repaired).isPositive();
        assertThat(meters.get(ScmMetrics.PERSON_DATA_REERASED).counter().count())
                .isEqualTo(repaired);
        assertThat(age(meters, gauges)).as("a finished pass resets the age").isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldFailAPassThatLeftAStoreUnrepairedAndKeepTheAgeOfTheLastFinishedPass() {
        var clock = MutableClock.atFixedInstant();
        var meters = new SimpleMeterRegistry();
        var counted = new ScmRestrictedIdentitySweep(
                jdbc, catalog, itemEventCatalog, tools, personRows, owners, requestRows, transactions, meters, clock);
        var gauges = GaugeFixtures.stored(meters, fixtureSql.first());
        counted.registerLastSuccess(gauges, GaugeFixtures.organizations(fixtureSql.first()));
        gauges.sample();
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long organization = organization();
        membership(organization, userId);
        restrict(nativeId, null);
        clock.advance(Duration.ofMinutes(20));

        try (var _ = new RefusingTrigger("github.organization_member", "DELETE", "user_id", userId)) {
            assertThatThrownBy(() -> pass(counted))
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
        assertThat(age(meters, gauges))
                .as("only a finished pass resets the age")
                .isEqualTo(1200.0);

        pass(counted);

        assertThat(memberships(organization, userId)).isZero();
        assertThat(age(meters, gauges)).isZero();
    }

    /** The schedule and a write run a pass in an organization. */
    private int pass(ScmRestrictedIdentitySweep swept) {
        return fixtureSql.first().bind().call(swept::repairAll);
    }

    private static double age(SimpleMeterRegistry meters, StoredGauges gauges) {
        gauges.sample();
        return meters.get(ScmMetrics.PERSON_DATA_RESTRICTED_SWEEP_LAST_SUCCESS)
                .gauge()
                .value();
    }

    /** A mirror row that holds the person's profile again. */
    private long restoredUser(long nativeId) {
        String login = "restored-" + nativeId;
        return Objects.requireNonNull(
                fixtureRows.queryForObject("""
                INSERT INTO provider_user(provider_user_key,server_id,login,name,email,avatar_url,html_url,type)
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
        organization.setServerId(provider);
        return Objects.requireNonNull(fixtureSql
                .read(rows -> organizations.saveAndFlush(organization))
                .getId());
    }

    private void membership(long organization, long userId) {
        fixtureRows.update(
                "INSERT INTO github.organization_member(organization_id,user_id,role) VALUES (?,?,'MEMBER')",
                organization,
                userId);
    }

    private long server(IdentityProviderType type, String url) {
        return Objects.requireNonNull(
                providers.saveAndFlush(new IdentityProvider(type, url)).getId());
    }

    private long restoredPerson(long server, String subject, String team) {
        return Objects.requireNonNull(fixtureRows.queryForObject("""
                INSERT INTO provider_user(server_id,provider_user_key,provider_team_id,name) VALUES (?,?,?,'Restored')
                RETURNING id
                """, Long.class, server, subject, team));
    }

    private void restrict(long nativeId, @Nullable UUID request) {
        restrict(provider, Long.toString(nativeId), "", request);
    }

    private void restrict(long server, String subject, String team, @Nullable UUID request) {
        fixtureRows.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind,active_request_id)"
                        + " VALUES (?,?,?,?,'ERASED',?)",
                UUID.randomUUID(),
                server,
                subject,
                team,
                request);
    }

    private long memberships(long organization, long userId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM github.organization_member WHERE organization_id=? AND user_id=?",
                Long.class,
                organization,
                userId));
    }

    private boolean tombstoned(long userId) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject("""
                SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL AND avatar_url='' AND html_url=''
                FROM provider_user WHERE id=?
                """, Boolean.class, userId));
    }

    private String xmin(long userId) {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT xmin::text FROM provider_user WHERE id=?", String.class, userId));
    }

    private String receipts(UUID request) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT concat_ws('|',state,completed_json,selections_json) FROM person_data_request WHERE id=?",
                String.class,
                request));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    }
}
