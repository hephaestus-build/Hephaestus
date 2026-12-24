package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.LoginProviderRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class ProjectTeamPlacementPersonDataIntegrationTest extends BaseIntegrationTest {

    private static final String STORE = "project_team_placement";
    private static final String IDENTIFIER = "sample-001";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountService accountService;

    @Autowired
    private ProjectTeamPlacementRepository placements;

    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private ApplicationContext beans;

    /** The store of the placements, the two that it depends on, and the sign-in events, which a disconnect adds to. */
    private PersonDataService personData;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ObjectMapper mapper;

    private Place course;
    private Place otherCourse;
    private String provider;

    private record Place(long workspace, String slug, UUID team) {}

    @BeforeEach
    void setUp() {
        personData = TestErasure.of(beans)
                .only(STORE, "identity", "auth_event", "account")
                .firstLook(Duration.ZERO)
                .build();
        course = place();
        otherCourse = place();
        provider = provider();
    }

    @Test
    void shouldExportAndErasePlacementsOfAccountBeforeIdentity() {
        long subject = account();
        long identity = identity(subject, provider, IDENTIFIER);
        UUID applied = insert(course, provider, "sample-002", subject, true);
        UUID pending = insert(course, provider, IDENTIFIER, null, false);
        UUID pendingElsewhere = insert(otherCourse, provider, IDENTIFIER, null, false);

        var store = store(STORE);
        assertThat(store.getOrder())
                .isEqualTo(-133)
                .isLessThan(store("identity").getOrder());
        var scope = new PersonScope(subject, List.of(), List.of());
        var selection = store.select(scope);
        assertThat(selection.rows())
                .extracting(RowKey::columns)
                .containsExactlyInAnyOrder(
                        Map.of("id", applied.toString(), "workspace_id", Long.toString(course.workspace())),
                        Map.of("id", pending.toString(), "workspace_id", Long.toString(course.workspace())),
                        Map.of(
                                "id",
                                pendingElsewhere.toString(),
                                "workspace_id",
                                Long.toString(otherCourse.workspace())));
        var export = store.export(selection, scope);
        assertThat(export)
                .allSatisfy(row -> {
                    assertThat(row.propertyNames())
                            .containsExactlyInAnyOrder(
                                    "id",
                                    "workspace_id",
                                    "team_id",
                                    "provider_registration_id",
                                    "identifier",
                                    "created_at",
                                    "applied_at");
                    assertThat(row.path("provider_registration_id").asString()).isEqualTo(provider);
                })
                .extracting(
                        row -> row.path("id").asString(),
                        row -> row.path("identifier").asString())
                .containsExactlyInAnyOrder(
                        tuple(applied.toString(), "sample-002"),
                        tuple(pending.toString(), IDENTIFIER),
                        tuple(pendingElsewhere.toString(), IDENTIFIER));

        long adminId = administrator();
        UUID request = personData.preview(adminId, subject, List.of()).request().getId();
        personData.requestErasure(request, adminId, true, false);
        ErasureFixtures.run(personData, request);

        var receipts = PersonDataStoreReceipt.counts(
                mapper, Objects.requireNonNull(personData.get(request).request().getCompletedJson()));
        assertThat(receipts).containsEntry(STORE, 3L).containsEntry("identity", 1L);
        assertThat(exists(applied)).isFalse();
        assertThat(exists(pending)).isFalse();
        assertThat(exists(pendingElsewhere)).isFalse();
        assertThat(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM identity WHERE id = ?)", Boolean.class, identity))
                .isFalse();
    }

    @Test
    void shouldKeepPlacementsWhenTheirProviderOrAccountDiffers() {
        long subject = account();
        long otherAccount = account();
        String otherProvider = provider();
        identity(subject, provider, IDENTIFIER);
        identity(otherAccount, otherProvider, IDENTIFIER);
        identity(otherAccount, provider, "sample-003");
        UUID pending = insert(course, provider, IDENTIFIER, null, false);
        UUID otherProviderPlacement = insert(course, otherProvider, IDENTIFIER, null, false);
        UUID otherAccountPlacement = insert(course, provider, "sample-003", null, false);
        UUID otherApplied = insert(otherCourse, provider, IDENTIFIER, otherAccount, true);

        var store = store(STORE);
        var scope = new PersonScope(subject, List.of(), List.of());
        assertThat(store.export(store.select(scope), scope))
                .extracting(
                        row -> row.path("id").asString(),
                        row -> row.path("provider_registration_id").asString(),
                        row -> row.path("identifier").asString())
                .containsExactly(tuple(pending.toString(), provider, IDENTIFIER));

        ErasureFixtures.eraseAccount(personData, subject);

        assertThat(exists(pending)).isFalse();
        assertThat(exists(otherProviderPlacement)).isTrue();
        assertThat(exists(otherAccountPlacement)).isTrue();
        assertThat(exists(otherApplied)).isTrue();
    }

    @Test
    void shouldKeepPendingPlacementWhenTheSignInIsDisconnected() {
        long subject = account();
        long disconnected = identity(subject, provider, IDENTIFIER);
        identity(subject, provider(), "sample-004");
        UUID pending = insert(course, provider, IDENTIFIER, null, false);
        UUID applied = insert(otherCourse, provider, IDENTIFIER, subject, true);
        long admin = administrator();
        UUID request = personData.preview(admin, subject, List.of()).request().getId();
        var store = store(STORE);
        var scope = new PersonScope(subject, List.of(), List.of());
        var beforeDisconnect = store.select(scope);
        assertThat(beforeDisconnect.rows())
                .extracting(row -> row.columns().get("id"))
                .containsExactlyInAnyOrder(pending.toString(), applied.toString());

        accountService.unlinkIdentity(subject, disconnected);

        assertThat(store.export(beforeDisconnect, scope))
                .extracting(row -> row.path("id").asString())
                .containsExactly(applied.toString());
        // The disconnect adds a sign-in event to what the preview listed, so the administrator previews again.
        assertThatThrownBy(() -> personData.requestErasure(request, admin, true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("The preview scope changed");
        UUID again = personData.preview(admin, subject, List.of()).request().getId();
        personData.requestErasure(again, admin, true, false);
        ErasureFixtures.run(personData, again);

        assertThat(exists(applied)).isFalse();
        assertThat(exists(pending)).isTrue();
    }

    @Test
    void shouldDeleteOnlyTheWorkspacesRowsWhenItIsPurged() {
        UUID local = insert(course, provider, IDENTIFIER, null, false);
        UUID elsewhere = insert(otherCourse, provider, IDENTIFIER, null, false);

        lifecycle.purgeWorkspace(course.slug());

        assertThat(exists(local)).isFalse();
        assertThat(exists(elsewhere)).isTrue();
    }

    @Test
    void shouldRefuseATeamFromAnotherWorkspace() {
        var crossed = new Place(course.workspace(), course.slug(), otherCourse.team());
        assertRefused(
                () -> insert(crossed, provider, IDENTIFIER, null, false), "23503", "sfk_project_team_placement_team");
    }

    @Test
    void shouldFindTheKeyOnlyInItsWorkspace() {
        UUID local = insert(course, provider, IDENTIFIER, null, false);

        assertThat(placements.findByKey(otherCourse.workspace(), provider, IDENTIFIER))
                .isEmpty();
        assertThat(placements.findByKey(course.workspace(), provider, IDENTIFIER))
                .hasValueSatisfying(row -> {
                    assertThat(row.id()).isEqualTo(local);
                    assertThat(row.teamId()).isEqualTo(course.team());
                    assertThat(row.appliedAt()).isNull();
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Sample-001", "sample 001", "sample\t001", "sample\u0007001"})
    void shouldRefuseAnIdentifierThatViolatesTheCheck(String identifier) {
        assertRefused(
                () -> insert(course, provider, identifier, null, false),
                "23514",
                "ck_project_team_placement_identifier");
    }

    @Test
    void shouldRefuseAnIdentifierLongerThan64Characters() {
        assertRefused(() -> insert(course, provider, "a".repeat(65), null, false), "22001", "character varying(64)");
        UUID boundary = insert(course, provider, "a".repeat(64), null, false);
        assertThat(exists(boundary)).isTrue();
    }

    @Test
    void shouldRequireBothAppliedFieldsOrNeither() {
        long subject = account();
        assertRefused(
                () -> insert(course, provider, IDENTIFIER, subject, false),
                "23514",
                "ck_project_team_placement_applied");
        assertRefused(
                () -> insert(course, provider, IDENTIFIER, null, true), "23514", "ck_project_team_placement_applied");
    }

    @Test
    void shouldRefuseADuplicateKeyEvenWhenTheTeamDiffers() {
        UUID original = insert(course, provider, IDENTIFIER, null, false);
        var sameWorkspace = new Place(course.workspace(), course.slug(), team(course.workspace()));
        assertRefused(
                () -> insert(sameWorkspace, provider, IDENTIFIER, null, false),
                "23505",
                "uk_project_team_placement_key");

        UUID separateProvider = insert(sameWorkspace, provider(), IDENTIFIER, null, false);
        assertThat(exists(original)).isTrue();
        assertThat(exists(separateProvider)).isTrue();
    }

    @Test
    void shouldDeleteTheRowWhenItsTeamIsDeleted() {
        UUID local = insert(course, provider, IDENTIFIER, null, false);
        UUID elsewhere = insert(otherCourse, provider, IDENTIFIER, null, false);

        jdbc.update("DELETE FROM project_team WHERE id = ? AND workspace_id = ?", course.team(), course.workspace());

        assertThat(exists(local)).isFalse();
        assertThat(exists(elsewhere)).isTrue();
    }

    @Test
    void shouldDeleteOnlyRowsOfTheDeletedProvider() {
        UUID local = insert(course, provider, IDENTIFIER, null, false);
        UUID elsewhere = insert(otherCourse, provider, IDENTIFIER, null, false);
        UUID separateProvider = insert(course, provider(), IDENTIFIER, null, false);

        jdbc.update("DELETE FROM login_provider WHERE registration_id = ?", provider);

        assertThat(exists(local)).isFalse();
        assertThat(exists(elsewhere)).isFalse();
        assertThat(exists(separateProvider)).isTrue();
    }

    @Test
    void shouldDeleteOnlyRowsOfTheDeletedAppliedAccount() {
        long account = account();
        UUID applied = insert(course, provider, IDENTIFIER, account, true);
        UUID pending = insert(otherCourse, provider, IDENTIFIER, null, false);

        jdbc.update("DELETE FROM account WHERE id = ?", account);

        assertThat(exists(applied)).isFalse();
        assertThat(exists(pending)).isTrue();
    }

    private PersonDataContributor store(String name) {
        return registry.stores().stream()
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private Place place() {
        String slug = "placement-" + UUID.randomUUID().toString().substring(0, 8);
        long workspace = Objects.requireNonNull(
                workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug)).getId());
        return new Place(workspace, slug, team(workspace));
    }

    private UUID team(long workspace) {
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Test team', now())",
                team,
                workspace);
        return team;
    }

    private String provider() {
        String registrationId = "test-" + UUID.randomUUID();
        LoginProviderRows.insertDisabled(jdbc, registrationId);
        return registrationId;
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Test account", Account.Status.ACTIVE))
                .getId());
    }

    private long administrator() {
        var admin = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
    }

    private long identity(long account, String registrationId, String identifier) {
        jdbc.update("""
            INSERT INTO identity_provider(type, server_url)
            SELECT type, base_url FROM login_provider WHERE registration_id = ?
            ON CONFLICT (type, server_url) DO NOTHING
            """, registrationId);
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO identity(account_id, provider_id, provider_user_key, linked_via, identifier)
                SELECT ?, p.id, ?, 'SIGN_IN', ?
                FROM identity_provider p
                JOIN login_provider l ON l.type = p.type AND l.base_url = p.server_url
                WHERE l.registration_id = ?
                RETURNING id
                """, Long.class, account, UUID.randomUUID().toString(), identifier, registrationId));
    }

    private UUID insert(
            Place place, String provider, String identifier, @Nullable Long appliedAccount, boolean applied) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO project_team_placement(id, workspace_id, team_id, provider_registration_id, identifier,
                                                applied_at, applied_account_id)
            VALUES (?, ?, ?, ?, ?, CASE WHEN ? THEN clock_timestamp() END, ?)
            """, id, place.workspace(), place.team(), provider, identifier, applied, appliedAccount);
        return id;
    }

    private boolean exists(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM project_team_placement WHERE id = ?)", Boolean.class, id));
    }

    private static void assertRefused(ThrowingCallable insert, String sqlState, String detail) {
        assertThatThrownBy(insert)
                .rootCause()
                .asInstanceOf(type(SQLException.class))
                .satisfies(failure -> {
                    assertThat(failure.getSQLState()).isEqualTo(sqlState);
                    assertThat(failure.getMessage()).contains(detail);
                });
    }
}
