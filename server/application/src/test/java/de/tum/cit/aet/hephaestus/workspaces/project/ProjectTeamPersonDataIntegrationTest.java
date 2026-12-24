package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.project.adapter.ProjectTeamPersonDataCatalog;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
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
    private ApplicationContext beans;

    /** The stores of a team, and the account. */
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
    private Place course;
    private Place other;

    /** A team of one workspace, with a version to decide about. */
    private record Place(long workspace, long practice, UUID team, UUID version) {}

    @BeforeEach
    void setUp() {
        personData = TestErasure.of(beans)
                .only("project_team_member", "team_decision", "account")
                .firstLook(Duration.ZERO)
                .build();
        databaseTestUtils.cleanDatabase();
        student = account();
        classmate = account();
        course = place();
        other = place();
    }

    @Test
    void shouldEraseThePersonInEveryWorkspaceAndKeepTheOthersAndTheDecisions() {
        UUID mine = decide(course, student);
        UUID abroad = decide(other, student);
        UUID theirs = decide(course, classmate);

        UUID request = eraseThroughARequest(student, false);

        // The stores did the work, and not a database cascade: one deleted its rows, one cleared its authors.
        var receipts = PersonDataStoreReceipt.counts(
                mapper, Objects.requireNonNull(personData.get(request).request().getCompletedJson()));
        assertThat(receipts).containsEntry("project_team_member", 2L).containsEntry("team_decision", 2L);
        assertThat(members(student)).isZero();
        assertThat(members(classmate)).isEqualTo(2);
        for (UUID decision : List.of(mine, abroad))
            assertThat(decision(decision)).containsEntry("decided_by", null).containsEntry("note", "We keep it");
        assertThat(decision(theirs)).containsEntry("decided_by", classmate);
    }

    @Test
    void shouldListOnlyThePersonsRowsWithTheFieldsOfEachStore() {
        UUID mine = decide(course, student);
        decide(course, classmate);

        var memberRecords = export("project_team_member", student);
        var decisionRecords = export("team_decision", student);

        assertThat(memberRecords)
                .hasSize(2)
                .allSatisfy(record -> assertThat(record.propertyNames())
                        .containsExactlyInAnyOrder("id", "workspace_id", "team_id", "joined_at"));
        assertThat(decisionRecords).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(mine.toString());
            assertThat(record.propertyNames())
                    .containsExactlyInAnyOrder(
                            "id",
                            "workspace_id",
                            "team_id",
                            "version_id",
                            "practice_id",
                            "problem_identity",
                            "state",
                            "note",
                            "decided_at");
        });
    }

    @Test
    void shouldEraseRowsWrittenAfterThePreviewAndChangeNothingWhenRunAgain() {
        var frozen = stores().values().stream()
                .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(scope(student))));
        Place late = place();
        UUID decision = decide(late, student);

        long first = erase(frozen, student);
        long again = erase(frozen, student);

        assertThat(first).isEqualTo(4);
        assertThat(again).isZero();
        assertThat(members(student)).isZero();
        assertThat(decision(decision)).containsEntry("decided_by", null);
    }

    @Test
    void shouldSelectAndChangeNothingForAnotherPersonOrAPersonWithoutAnAccount() {
        UUID mine = decide(course, student);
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
        assertThat(decision(mine)).containsEntry("decided_by", student);
    }

    @Test
    void shouldCompleteARequestAdmittedBeforeTheStoresWereAdded() {
        UUID mine = decide(course, student);

        UUID request = eraseThroughARequest(student, true);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(members(student)).isZero();
        assertThat(decision(mine)).containsEntry("decided_by", null);
    }

    @Test
    void shouldEraseTheSameThroughAnAccountErasure() {
        UUID mine = decide(course, student);

        ErasureFixtures.eraseAccount(personData, student);

        assertThat(members(student)).isZero();
        assertThat(decision(mine)).containsEntry("decided_by", null).containsEntry("note", "We keep it");
    }

    private Place place() {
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
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                id,
                team));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days')",
                version,
                id,
                item,
                classmate);
        return new Place(id, Objects.requireNonNull(scenario.practice().getId()), team, version);
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
    }

    private UUID decide(Place place, long by) {
        UUID decision = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, version_id, practice_id, problem_identity,"
                        + " root_id, state, note, decided_by, decided_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'p', ?, 'OPEN', 'We keep it', ?, now())",
                decision,
                place.workspace(),
                place.team(),
                place.version(),
                place.practice(),
                decision,
                by);
        return decision;
    }

    private long members(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM project_team_member WHERE account_id = ?", Long.class, account));
    }

    private Map<String, @Nullable Object> decision(UUID id) {
        return jdbc.queryForMap("SELECT decided_by, note FROM team_decision WHERE id = ?", id);
    }

    private Map<String, PersonDataContributor> stores() {
        return catalog.contributors().stream().collect(Collectors.toMap(PersonDataContributor::store, store -> store));
    }

    private List<JsonNode> export(String name, long account) {
        PersonDataContributor store = Objects.requireNonNull(stores().get(name));
        return store.export(store.select(scope(account)), scope(account));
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
        ErasureFixtures.run(personData, id);
        return id;
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }
}
