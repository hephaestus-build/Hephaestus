package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.project.adapter.HostGrantPersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a person-data request lists and erases of a person's host grants and approved pairing requests (ADR 0166), also
 * when an earlier release admitted the request.
 */
class HostGrantPersonDataIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private HostGrantPersonDataCatalog catalog;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private Workspace course;
    private long student;
    private long classmate;
    private UUID team;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "course-" + UUID.randomUUID().toString().substring(0, 8)));
        student = account();
        classmate = account();
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        memberships.createMembership(course, classmate, WorkspaceRole.MEMBER);
        team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cup return', now())",
                team,
                id());
        for (long account : new long[] {student, classmate}) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (?, ?, ?, ?, now())",
                    UUID.randomUUID(),
                    id(),
                    team,
                    account);
        }
    }

    @Test
    void shouldListThePersonsGrantsAndApprovedRequestsWithoutTheirHashes() {
        UUID grant = grant(student);
        UUID pairing = approvedPairing(student);
        grant(classmate);
        approvedPairing(classmate);
        pendingPairing();

        var grants = export(grantStore(), student);
        var pairings = export(pairingStore(), student);

        assertThat(grants).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(grant.toString());
            assertThat(record.path("team_id").asString()).isEqualTo(team.toString());
            assertThat(record.has("token_hash")).isFalse();
        });
        assertThat(pairings).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(pairing.toString());
            assertThat(record.has("code_hash")).isFalse();
            assertThat(record.has("code_challenge")).isFalse();
        });
    }

    @Test
    void shouldEraseAlsoARequestApprovedAfterThePreviewAndChangeNothingWhenRunAgain() {
        grant(student);
        var grants = grantStore();
        var pairings = pairingStore();
        var frozenGrants = grants.select(scope(student));
        var frozenPairings = pairings.select(scope(student));
        UUID late = approvedPairing(student);

        erase(grants, frozenGrants, scope(student));
        erase(pairings, frozenPairings, scope(student));

        assertThat(count("SELECT count(*) FROM host_grant WHERE account_id = ?", student))
                .isZero();
        assertThat(count("SELECT count(*) FROM host_pairing WHERE id = ?", late))
                .isZero();
        assertThat(erase(grants, frozenGrants, scope(student))).isZero();
        assertThat(erase(pairings, frozenPairings, scope(student))).isZero();
    }

    @Test
    void shouldSelectAndChangeNothingForAnotherPersonOrAPersonWithoutAnAccount() {
        UUID grant = grant(student);
        UUID pairing = approvedPairing(student);
        UUID pending = pendingPairing();

        for (var store : List.of(grantStore(), pairingStore())) {
            for (PersonScope other :
                    new PersonScope[] {scope(classmate), new PersonScope(null, List.of(), List.of())}) {
                var selected = store.select(other);
                assertThat(selected.rows()).isEmpty();
                assertThat(erase(store, selected, other)).isZero();
            }
        }
        assertThat(count("SELECT count(*) FROM host_grant WHERE id = ?", grant)).isOne();
        assertThat(count("SELECT count(*) FROM host_pairing WHERE id = ?", pairing))
                .isOne();
        assertThat(count("SELECT count(*) FROM host_pairing WHERE id = ?", pending))
                .isOne();
    }

    @Test
    void shouldCompleteAnErasureAdmittedBeforeTheStoresWereAddedAndEraseTheRowsItself() {
        UUID grant = grant(student);
        UUID pairing = approvedPairing(student);
        UUID classmatesGrant = grant(classmate);

        UUID request = eraseThroughARequest(student, true);

        var completed = personData.get(request).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        // The receipts count what each store erased itself. A later cascade from the team membership would count 0.
        assertThat(PersonDataStoreReceipt.counts(mapper, completed.getCompletedJson()))
                .containsEntry("host_grant", 1L)
                .containsEntry("host_pairing", 1L);
        assertThat(count("SELECT count(*) FROM host_grant WHERE id = ?", grant)).isZero();
        assertThat(count("SELECT count(*) FROM host_pairing WHERE id = ?", pairing))
                .isZero();
        assertThat(count("SELECT count(*) FROM host_grant WHERE id = ?", classmatesGrant))
                .isOne();
    }

    @Test
    void shouldRunBeforeEveryTeamStoreWhoseErasureCascadesToTheseRows() {
        var hostOrders = catalog.contributors().stream()
                .map(PersonDataContributor::getOrder)
                .toList();
        var teamOrders = catalogs.stream()
                .flatMap(owner -> owner.contributors().stream())
                .filter(store -> store.store().startsWith("project_team")
                        || store.store().startsWith("team_"))
                .map(PersonDataContributor::getOrder)
                .toList();

        assertThat(teamOrders).as("the project team stores are registered").isNotEmpty();
        assertThat(hostOrders)
                .allSatisfy(order -> assertThat(order)
                        .isLessThan(teamOrders.stream()
                                .mapToInt(Integer::intValue)
                                .min()
                                .orElseThrow()));
    }

    /** An administrator's erasure of the person, optionally as an earlier release froze it: without these stores. */
    private UUID eraseThroughARequest(long subject, boolean admittedByAnEarlierRelease) {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var preview = personData.preview(administratorId, subject, List.of());
        UUID id = preview.request().getId();
        personData.requestErasure(id, administratorId, true, false);
        if (admittedByAnEarlierRelease) {
            var selections =
                    mapper.readValue(Objects.requireNonNull(preview.request().getSelectionsJson()), ObjectNode.class);
            selections.remove("host_grant");
            selections.remove("host_pairing");
            jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", selections.toString(), id);
        }
        personData.run(id);
        return id;
    }

    private PersonDataContributor grantStore() {
        return store("host_grant");
    }

    private PersonDataContributor pairingStore() {
        return store("host_pairing");
    }

    private PersonDataContributor store(String name) {
        return catalog.contributors().stream()
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private List<JsonNode> export(PersonDataContributor store, long account) {
        return store.export(store.select(scope(account)), scope(account));
    }

    private long erase(PersonDataContributor store, PersonDataSelection selection, PersonScope scope) {
        return Objects.requireNonNull(transactions.execute(status -> store.erase(selection, scope)));
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
    }

    private long id() {
        return Objects.requireNonNull(course.getId());
    }

    private UUID grant(long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO host_grant(id, workspace_id, team_id, account_id, host_kind, token_hash, created_at,"
                        + " expires_at) VALUES (?, ?, ?, ?, 'FIGJAM', ?, now(), now() + interval '60 minutes')",
                id,
                id(),
                team,
                account,
                hash());
        return id;
    }

    private UUID approvedPairing(long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO host_pairing(id, code_hash, code_choices, code_challenge, host_kind, status,"
                        + " approved_account_id, workspace_id, team_id, created_at, expires_at) VALUES (?, ?, ?,"
                        + " 'challenge', 'FIGMA_DESIGN', 'APPROVED', ?, ?, ?, now(), now() + interval '5 minutes')",
                id,
                hash(),
                "BCDFGHJK,LMNPQRST,VWXZBCDF",
                account,
                id(),
                team);
        return id;
    }

    private UUID pendingPairing() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO host_pairing(id, code_hash, code_choices, code_challenge, host_kind, status, created_at,"
                        + " expires_at) VALUES (?, ?, ?, 'challenge', 'APOLLON', 'PENDING', now(),"
                        + " now() + interval '5 minutes')",
                id,
                hash(),
                "BCDFGHJK,LMNPQRST,VWXZBCDF");
        return id;
    }

    private static String hash() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }

    private long count(String sql, Object argument) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, argument));
    }
}
