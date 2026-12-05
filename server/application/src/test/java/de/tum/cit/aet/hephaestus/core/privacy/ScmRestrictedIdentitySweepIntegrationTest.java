package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.sync.MutableClock;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.integration.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.integration.scm.privacy.ScmPersonDataCatalog;
import de.tum.cit.aet.hephaestus.integration.scm.privacy.ScmRestrictedIdentitySweep;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * The restricted-identity sweep removes the SCM data that a provider sync stored again for an erased identity (#6185).
 * Rows are seeded before the restriction, as a write whose trigger read ran before the erasure committed lands them.
 */
class ScmRestrictedIdentitySweepIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ScmRestrictedIdentitySweep sweep;

    @Autowired
    private ScmPersonDataCatalog catalog;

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
        var request = new PersonDataRequest();
        request.setSelectionsJson(mapper.writeValueAsString(Map.of(
                "user",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of("id", Long.toString(userId))))),
                "organization_membership",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "organization_id", Long.toString(frozenOrganization), "user_id", Long.toString(userId))))))));
        request.startErasure(null);
        if (state == PersonDataRequest.State.FAILED) request.fail("STORE_ERASURE_FAILED");
        requests.saveAndFlush(request);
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
                .as("the frozen profile stays the request's")
                .isFalse();
        assertThat(receipts(request.getId())).isEqualTo(receiptsBefore);
    }

    @Test
    void shouldTombstoneABrandNewRestoredMirrorRowAndRemoveItsMembership() {
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long organization = organization();
        membership(organization, userId);
        restrict(nativeId, null);

        sweep.repairAll();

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
        sweep.repairAll();
        String version = xmin(userId);

        sweep.repairAll();

        assertThat(xmin(userId)).as("the second pass writes no row version").isEqualTo(version);
        assertThat(tombstoned(userId)).isTrue();
        assertThat(memberships(organization, userId)).isZero();
    }

    @Test
    void shouldCountRepairedIdentitiesAndResetTheAgeOfTheLastPass() {
        var clock = MutableClock.atFixedInstant();
        var meters = new SimpleMeterRegistry();
        var counted = new ScmRestrictedIdentitySweep(jdbc, catalog, requestRows, transactions, meters, clock);
        assertThat(age(meters)).isZero();
        clock.advance(Duration.ofMinutes(20));
        assertThat(age(meters)).isEqualTo(1200.0);
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        restrict(nativeId, null);

        int repaired = counted.repairAll();

        assertThat(tombstoned(userId)).isTrue();
        assertThat(repaired).isPositive();
        assertThat(meters.get(ScmMetrics.PERSON_DATA_REERASED).counter().count())
                .isEqualTo(repaired);
        assertThat(age(meters)).as("a finished pass resets the age").isZero();
    }

    @Test
    void shouldFailAPassThatLeftAStoreUnrepairedAndKeepTheAgeOfTheLastFinishedPass() {
        var clock = MutableClock.atFixedInstant();
        var meters = new SimpleMeterRegistry();
        var counted = new ScmRestrictedIdentitySweep(jdbc, catalog, requestRows, transactions, meters, clock);
        long nativeId = nativeId();
        long userId = restoredUser(nativeId);
        long organization = organization();
        membership(organization, userId);
        restrict(nativeId, null);
        clock.advance(Duration.ofMinutes(20));

        try (var _ = new RefusingTrigger("organization_membership", "DELETE", "user_id", userId)) {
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

    private static double age(SimpleMeterRegistry meters) {
        return meters.get(ScmMetrics.PERSON_DATA_RESTRICTED_SWEEP_LAST_SUCCESS)
                .gauge()
                .value();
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
        organization.setProvider(providers.findById(provider).orElseThrow());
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
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind,active_request_id)"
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
