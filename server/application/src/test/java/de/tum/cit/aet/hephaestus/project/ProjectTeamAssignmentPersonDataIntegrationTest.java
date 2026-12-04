package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.sql.SQLException;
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
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class ProjectTeamAssignmentPersonDataIntegrationTest extends BaseIntegrationTest {

    private static final String STORE = "project_team_assignment";
    private static final String IDENTIFIER = "sample-001";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ProjectTeamAssignmentRepository assignments;

    @Autowired
    private PersonDataRegistry registry;

    @Autowired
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
        course = place();
        otherCourse = place();
        provider = provider();
    }

    @Test
    void shouldExportAndEraseOnlyAppliedRowsBeforeIdentityErasure() {
        long subject = account();
        UUID applied = insert(course, provider, IDENTIFIER, subject, true);
        UUID appliedElsewhere = insert(otherCourse, provider, "sample-002", subject, true);
        UUID pending = insert(otherCourse, provider, IDENTIFIER, null, false);

        var store = store(STORE);
        assertThat(store.getOrder())
                .isEqualTo(-133)
                .isLessThan(store("identity").getOrder());
        var scope = new PersonScope(subject, List.of(), List.of());
        var selection = store.select(scope);
        assertThat(selection.rows())
                .as("only applied rows enter the preview")
                .extracting(RowKey::columns)
                .containsExactlyInAnyOrder(
                        Map.of("id", applied.toString(), "workspace_id", Long.toString(course.workspace())),
                        Map.of(
                                "id",
                                appliedElsewhere.toString(),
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
                        tuple(applied.toString(), IDENTIFIER), tuple(appliedElsewhere.toString(), "sample-002"));

        var admin = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        UUID request = personData.preview(adminId, subject, List.of()).request().getId();
        personData.requestErasure(request, adminId, true, false);
        personData.run(request);

        var receipts = PersonDataStoreReceipt.counts(
                mapper, Objects.requireNonNull(personData.get(request).request().getCompletedJson()));
        assertThat(receipts).containsEntry(STORE, 2L);
        assertThat(exists(applied)).isFalse();
        assertThat(exists(appliedElsewhere)).isFalse();
        assertThat(exists(pending)).as("the pending row has no applied account").isTrue();
    }

    @Test
    void shouldKeepAppliedAndPendingRowsWhenAnotherAccountIsErased() {
        UUID applied = insert(course, provider, IDENTIFIER, account(), true);
        UUID pending = insert(course, provider(), IDENTIFIER, null, false);

        personData.eraseForAccount(account());

        assertThat(exists(applied)).isTrue();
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
                () -> insert(crossed, provider, IDENTIFIER, null, false), "23503", "sfk_project_team_assignment_team");
    }

    @Test
    void shouldFindTheKeyOnlyInItsWorkspace() {
        UUID local = insert(course, provider, IDENTIFIER, null, false);

        assertThat(assignments.findByKey(otherCourse.workspace(), provider, IDENTIFIER))
                .isEmpty();
        assertThat(assignments.findByKey(course.workspace(), provider, IDENTIFIER))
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
                "ck_project_team_assignment_identifier");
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
                "ck_project_team_assignment_applied");
        assertRefused(
                () -> insert(course, provider, IDENTIFIER, null, true), "23514", "ck_project_team_assignment_applied");
    }

    @Test
    void shouldRefuseADuplicateKeyEvenWhenTheTeamDiffers() {
        UUID original = insert(course, provider, IDENTIFIER, null, false);
        var sameWorkspace = new Place(course.workspace(), course.slug(), team(course.workspace()));
        assertRefused(
                () -> insert(sameWorkspace, provider, IDENTIFIER, null, false),
                "23505",
                "uk_project_team_assignment_key");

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
        String slug = "assignment-" + UUID.randomUUID().toString().substring(0, 8);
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
        jdbc.update("""
            INSERT INTO login_provider(registration_id, type, display_name, base_url, client_id,
                                       client_secret, scopes, enabled, seeded_from_env)
            VALUES (?, 'OIDC', 'Test provider', ?, 'test-client', 'unused', 'openid', false, false)
            """, registrationId, "https://example.invalid/" + registrationId);
        return registrationId;
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Test account", Account.Status.ACTIVE))
                .getId());
    }

    private UUID insert(
            Place place, String provider, String identifier, @Nullable Long appliedAccount, boolean applied) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO project_team_assignment(id, workspace_id, team_id, provider_registration_id, identifier,
                                                applied_at, applied_account_id)
            VALUES (?, ?, ?, ?, ?, CASE WHEN ? THEN clock_timestamp() END, ?)
            """, id, place.workspace(), place.team(), provider, identifier, applied, appliedAccount);
        return id;
    }

    private boolean exists(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM project_team_assignment WHERE id = ?)", Boolean.class, id));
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
