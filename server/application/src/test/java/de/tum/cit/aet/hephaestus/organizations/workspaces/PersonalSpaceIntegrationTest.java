package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.organizations.membership.MembershipPersonDataCatalog;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database keeps a personal space's kind, owner and one member, and only the request filter's lookup finds it
 * (KR-06).
 */
class PersonalSpaceIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private LlmUsageEventRepository usage;

    @Autowired
    private WorkspaceSummaryQuery summaries;

    @Autowired
    private McpWorkspaceDirectory mcpDirectory;

    @Autowired
    private MembershipPersonDataCatalog membershipData;

    @Autowired
    private WorkspacePersonDataCatalog workspaceData;

    @Autowired
    private PersonDataService personDataService;

    @Autowired
    private WorkspaceMemberships workspaceMemberships;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WorkspaceNamespaceReservation namespaceReservation;

    @Autowired
    private WorkspaceSlugService slugs;

    @Autowired
    private TransactionTemplate transactions;

    private long ownerId;
    private long spaceId;
    private String slug;

    @BeforeEach
    void space() {
        ownerId = Objects.requireNonNull(persistAccount("Personal owner").getId());
        spaceId = PersonalSpaceFixtures.insert(jdbc, ownerId);
        slug = Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT slug FROM workspace WHERE id = ?", String.class, spaceId));
    }

    @Test
    void shouldRefuseASecondMemberAndAnAdminOrOwnerRole() {
        long otherId = Objects.requireNonNull(persistAccount("Someone else").getId());

        assertRefused(
                () -> fixtureRows.update(
                        "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')",
                        spaceId,
                        otherId),
                "a personal space has one member");
        for (String role : new String[] {"ADMIN", "OWNER"}) {
            assertRefused(
                    () -> fixtureRows.update(
                            "UPDATE membership SET role = ? WHERE workspace_id = ? AND account_id = ?",
                            role,
                            spaceId,
                            ownerId),
                    "a personal space has one member");
        }
    }

    @Test
    void shouldRefuseMovingAnotherMembershipIntoThePersonalSpace() {
        long otherId = Objects.requireNonNull(persistAccount("Team member").getId());
        long teamId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("team-of-the-member"))
                .getId();
        fixtureRows.update(
                "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')", teamId, otherId);

        assertRefused(
                () -> fixtureRows.update(
                        "UPDATE membership SET workspace_id = ? WHERE workspace_id = ? AND account_id = ?",
                        spaceId,
                        teamId,
                        otherId),
                "a personal space has one member");
        // The owner's own row may not become another account's either.
        assertRefused(
                () -> fixtureRows.update(
                        "UPDATE membership SET account_id = ? WHERE workspace_id = ? AND account_id = ?",
                        otherId,
                        spaceId,
                        ownerId),
                "a personal space has one member");
    }

    @Test
    void shouldRefuseAChangedOwnerOrKind() {
        long otherId = Objects.requireNonNull(persistAccount("Someone else").getId());
        long teamId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("team-stays-team"))
                .getId();

        assertRefused(
                () -> fixtureRows.update("UPDATE workspace SET personal_account_id = ? WHERE id = ?", otherId, spaceId),
                "keeps its kind and its personal owner");
        // A valid personal slug and owner in the same update, so only the kind trigger can refuse it.
        assertRefused(
                () -> fixtureRows.update(
                        "UPDATE workspace SET kind = 'PERSONAL', personal_account_id = ?, slug = ?" + " WHERE id = ?",
                        otherId,
                        PersonalSpaceFixtures.slug(),
                        teamId),
                "keeps its kind and its personal owner");
    }

    @Test
    void shouldRefuseAPersonalSlugForATeam() {
        assertRefused(
                () -> fixtureRows.update(
                        "INSERT INTO workspace (slug, display_name, account_login, account_type, status)"
                                + " VALUES (?, 'Team', 'team-login', 'ORG', 'ACTIVE')",
                        PersonalSpaceFixtures.slug()),
                "chk_workspace_slug_assignable");
    }

    @Test
    void shouldMissAPersonalSpaceInEveryTeamLookupAndFindItOnlyInTheRequestFilters() {
        assertThat(workspaces.findAnyKindByWorkspaceSlug(slug)).isPresent();

        assertThat(workspaces.findByWorkspaceSlug(slug)).isEmpty();
        assertThat(mcpDirectory.findActiveBySlug(slug)).as("MCP").isEmpty();
        assertThat(workspaces.findActiveIdBySlug(slug)).as("user view").isEmpty();
        Optional<Workspace> locked =
                Objects.requireNonNull(transactions.execute(status -> workspaces.findByWorkspaceSlugForUpdate(slug)));
        assertThat(locked).as("instance budget write").isEmpty();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(slug))
                .as("provider routing")
                .isEmpty();
        assertThat(workspaces.findAllByKind(WorkspaceKind.TEAM))
                .as("startup activation")
                .noneMatch(workspace -> workspace.getId() == spaceId);
        assertThat(OrganizationJobs.workspace(spaceId)
                        .call(() -> usage.aggregateWorkspace(
                                spaceId, Instant.EPOCH, Instant.now().plusSeconds(60))))
                .as("instance LLM usage report")
                .isEmpty();
        assertThat(summaries.findTeamIds(Set.of(spaceId))).as("model sharing").isEmpty();
    }

    /**
     * An instance admin's preview and export of an account select its team memberships, and name its personal space only
     * by the space's slug and creation time.
     */
    @Test
    void shouldSelectTeamMembershipsAndNameThePersonalSpaceOnlyByItsSlugAndCreationTime() {
        long teamId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("team-of-the-subject"))
                .getId();
        fixtureRows.update(
                "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')", teamId, ownerId);
        var memberships = personDataSteps.of(membershipData).stream()
                .filter(store -> store.store().equals("membership"))
                .findFirst()
                .orElseThrow();
        var subject = new PersonScope(ownerId, List.of(), List.of());

        assertThat(PersonDataBundles.records(memberships, memberships.select(subject), subject))
                .singleElement()
                .satisfies(row -> assertThat(row.get("workspace_id").asLong()).isEqualTo(teamId));
        // The conversation copy store deletes the sandboxes of both, the personal space's too.
        assertThat(workspaceMemberships.workspaceIds(ownerId)).containsExactlyInAnyOrder(teamId, spaceId);
        // The personal space store names the space by its slug and creation time, and nothing else of it.
        var spaces = personDataSteps.of(workspaceData).stream()
                .filter(store -> store.store().equals("workspace"))
                .findFirst()
                .orElseThrow();
        var selected = spaces.select(subject);
        assertThat(selected.rows())
                .singleElement()
                .satisfies(row -> assertThat(row.columns()).containsEntry("id", Long.toString(spaceId)));
        assertThat(PersonDataBundles.records(spaces, selected, subject))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("slug").asString()).isEqualTo(slug);
                    assertThat(row.propertyNames()).containsExactlyInAnyOrder("slug", "created_at");
                });
    }

    /**
     * The erasure of the account ends a personal space that hosted a turn, with everything in it. Its address stays
     * reserved only as a keyed token, and a team's reservation stays as it is (#5094).
     */
    @Test
    void shouldEndThePersonalSpaceAndKeepOnlyATokenOfItsAddressWhenTheAccountIsErased() {
        var team = WorkspaceTestFixtures.saveWithSettings(
                workspaces, fixtureSql, WorkspaceTestFixtures.activeWorkspace("team-beside-the-space"));
        String teamSlug = team.getWorkspaceSlug();
        assertThat(reserved(slug)).isTrue();
        // An audit row holds its workspace: its key has no delete action, so the teardown must remove it.
        long spaceTrail = auditRow(spaceId);
        long teamTrail = auditRow(team.getId());
        var databaseOwner = PostgreSQLTestContainer.ownerJdbc();
        for (long workspace : List.of(spaceId, team.getId()))
            databaseOwner.update(
                    "INSERT INTO learning_settings(workspace_id,catalog_installed_at) VALUES (?,now())"
                            + " ON CONFLICT (workspace_id) DO NOTHING",
                    workspace);

        personDataService.eraseForAccount(ownerId);

        assertThat(workspaces.findById(spaceId)).isEmpty();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM membership WHERE workspace_id = ?", Long.class, spaceId))
                .isZero();
        for (String settings : List.of("learning_settings", "review_settings"))
            assertThat(databaseOwner.queryForList("SELECT workspace_id FROM " + settings, Long.class))
                    .as(settings)
                    .contains(team.getId())
                    .doesNotContain(spaceId);
        assertThat(reserved(slug)).isFalse();
        assertThat(reserved(namespaceReservation.slugToken(slug))).isTrue();
        assertThat(slugs.isReserved(slug))
                .as("a new personal space never draws the address")
                .isTrue();
        assertThat(reserved(teamSlug)).isTrue();
        var spaceEvents = WorkspaceTestFixtures.readInWorkspace(
                fixtureRows,
                spaceId,
                bound -> bound.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE id = ?", Long.class, spaceTrail));
        assertThat(spaceEvents).isZero();
        var teamEvents = WorkspaceTestFixtures.readInWorkspace(
                fixtureRows,
                team.getId(),
                bound -> bound.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE id = ?", Long.class, teamTrail));
        assertThat(teamEvents).isOne();
    }

    private long auditRow(long workspaceId) {
        return Objects.requireNonNull(WorkspaceTestFixtures.readInWorkspace(
                fixtureRows,
                workspaceId,
                bound -> bound.queryForObject(
                        "INSERT INTO config_audit_event (workspace_id, actor_kind, entity_type, entity_id, action, changed_keys)"
                                + " VALUES (?, 'SYSTEM', 'WORKSPACE_ROLE', 'member', 'CREATED', '{role}') RETURNING id",
                        Long.class,
                        workspaceId)));
    }

    private boolean reserved(String reservation) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM workspace_slug_reservation WHERE slug = ?)", Boolean.class, reservation));
    }

    private static void assertRefused(Runnable write, String reason) {
        assertThatThrownBy(write::run).isInstanceOf(DataAccessException.class).hasMessageContaining(reason);
    }
}
