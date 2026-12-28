package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataReceiptCounts;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.project.adapter.ProjectTeamPersonDataCatalog;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a person-data request lists and erases of a person's project teams and team decisions (ADR 0165), also when an
 * earlier release admitted the request. The rows are written with SQL, because nothing writes them yet.
 */
class ProjectTeamPersonDataIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ProjectTeamPersonDataCatalog catalog;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    private long student;
    private long classmate;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        student = account();
        classmate = account();
        joinATeam();
        joinATeam();
    }

    @Test
    void shouldEraseThePersonInEveryWorkspaceAndKeepTheOthers() {
        UUID request = eraseThroughARequest(student, false);

        // The store did the work, and not a database cascade.
        var receipts = PersonDataReceiptCounts.of(
                mapper, Objects.requireNonNull(personData.get(request).request().getCompletedJson()));
        assertThat(receipts).containsEntry("project_team_member", 2L);
        assertThat(members(student)).isZero();
        assertThat(members(classmate)).isEqualTo(2);
    }

    @Test
    void shouldListOnlyThePersonsRowsWithTheFieldsOfEachStore() {
        var memberRecords = export("project_team_member", student);

        assertThat(memberRecords)
                .hasSize(2)
                .allSatisfy(record -> assertThat(record.propertyNames())
                        .containsExactlyInAnyOrder("id", "workspace_id", "team_id", "joined_at"));
    }

    @Test
    void shouldEraseRowsWrittenAfterThePreviewAndChangeNothingWhenRunAgain() {
        var frozen = stores().values().stream()
                .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(scope(student))));
        joinATeam();

        long first = erase(frozen, student);
        long again = erase(frozen, student);

        assertThat(first).isEqualTo(3);
        assertThat(again).isZero();
        assertThat(members(student)).isZero();
    }

    @Test
    void shouldSelectAndChangeNothingForAnotherPersonOrAPersonWithoutAnAccount() {
        long outsider = account();

        for (PersonScope person : List.of(scope(outsider), new PersonScope(null, List.of(), List.of()))) {
            for (PersonDataContributor store : stores().values()) {
                var selected = store.select(person);
                assertThat(selected.rows()).isEmpty();
                assertThat(transactions.<Long>execute(status -> store.erase(selected, person)))
                        .isZero();
            }
        }
        assertThat(members(student)).isEqualTo(2);
    }

    @Test
    void shouldCompleteARequestAdmittedBeforeTheStoresWereAdded() {
        UUID request = eraseThroughARequest(student, true);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(members(student)).isZero();
    }

    @Test
    void shouldEraseTheSameThroughAnAccountErasure() {
        personData.eraseForAccount(student);

        assertThat(members(student)).isZero();
    }

    /** A new workspace with a team that both persons are in. */
    private void joinATeam() {
        var scenario = data.scenario();
        Workspace workspace = scenario.workspace();
        long id = Objects.requireNonNull(workspace.getId());
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())", team, id);
        for (long account : new long[] {student, classmate}) {
            memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    id,
                    team,
                    account);
        }
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
    }

    private long members(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM project_team_member WHERE account_id = ?", Long.class, account));
    }

    private Map<String, PersonDataContributor> stores() {
        return catalog.contributors().stream().collect(Collectors.toMap(PersonDataContributor::store, store -> store));
    }

    private List<JsonNode> export(String name, long account) {
        PersonDataContributor store = Objects.requireNonNull(stores().get(name));
        return PersonDataBundles.records(store, store.select(scope(account)), scope(account));
    }

    private long erase(Map<String, PersonDataSelection> frozen, long account) {
        return catalog.contributors().stream()
                .mapToLong(store -> Objects.requireNonNull(transactions.<Long>execute(
                        status -> store.erase(Objects.requireNonNull(frozen.get(store.store())), scope(account)))))
                .sum();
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
            stores().keySet().forEach(selections::remove);
            jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", selections.toString(), id);
        }
        personData.run(id);
        return id;
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }
}
