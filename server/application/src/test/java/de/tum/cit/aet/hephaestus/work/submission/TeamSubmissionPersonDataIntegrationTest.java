package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.submission.adapter.TeamSubmissionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.adapter.ProjectTeamPersonDataCatalog;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a person-data request lists and erases of the work that a person submitted for their team (ADR 0165), also when
 * an earlier release admitted the request. The work stays with the team; the person's notes and name go. The rows are
 * written with SQL, because nothing writes them yet.
 */
class TeamSubmissionPersonDataIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private TeamSubmissionPersonDataCatalog catalog;

    @Autowired
    private ProjectTeamPersonDataCatalog teams;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private WorkspaceRepository workspaces;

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

    @Autowired
    private SourceSuppressions sources;

    private long student;
    private long classmate;
    private Board course;
    private Board other;

    private record Board(long workspace, UUID team, long item) {}

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        student = account(Account.Status.ACTIVE);
        classmate = account(Account.Status.ACTIVE);
        course = board("course");
        other = board("other-course");
    }

    /**
     * K3, K4, K7 and K8: the team keeps each version in its state, without the person or their note. The export of the
     * person lists nothing, and no new version takes them.
     */
    @Test
    void shouldKeepEveryVersionOfThePersonWithoutThePersonOrTheirNote() {
        UUID available = submit(course, student);
        UUID withdrawn = submit(course, student);
        end(withdrawn, "WITHDRAWN");
        UUID expired = submit(other, student);
        end(expired, "EXPIRED");
        UUID theirs = submit(course, classmate);
        UUID leftBehind = submit(other, student);
        // A version in a team that the person has left since.
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", other.team(), student);

        eraseThroughARequest(student, false);

        for (UUID version : List.of(available, leftBehind)) {
            assertThat(version(version))
                    .containsEntry("state", "AVAILABLE")
                    .containsEntry("submitted_by", null)
                    .containsEntry("title", "Cup return");
            assertThat(notes(version)).isZero();
            assertThat(work(version)).isEqualTo(2);
            assertThat(sourceKeys(version)).isOne();
        }
        assertThat(version(withdrawn)).containsEntry("state", "WITHDRAWN").containsEntry("submitted_by", null);
        assertThat(version(expired)).containsEntry("state", "EXPIRED").containsEntry("submitted_by", null);
        assertThat(version(theirs)).containsEntry("state", "AVAILABLE").containsEntry("submitted_by", classmate);
        assertThat(notes(theirs)).isOne();
        assertThat(work(theirs)).isEqualTo(2);

        for (String store : stores().keySet())
            assertThat(export(store, student)).as(store).isEmpty();
        assertThat(export("team_item_version", classmate))
                .singleElement()
                .satisfies(record -> assertThat(record.path("id").asString()).isEqualTo(theirs.toString()));
        assertThatThrownBy(() -> submit(course, student)).isInstanceOf(DataIntegrityViolationException.class);
    }

    /**
     * A restriction withholds the team's work and its reviews from every reader, the person too. Their own versions and
     * notes stay in their export.
     */
    @Test
    void shouldListThePersonsVersionsAndNotesWhileARestrictionWithholdsTheTeamsWork() {
        UUID mine = submit(course, student);
        long provider = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO identity_provider(type, server_url) VALUES ('GITLAB', ?) RETURNING id",
                Long.class,
                "https://" + Unique.name("export") + ".example.test"));
        jdbc.update(
                "INSERT INTO identity(account_id, provider_id, provider_user_key, linked_via)"
                        + " VALUES (?, ?, 'student', 'MANUAL')",
                student,
                provider);

        databaseTestUtils.erase(provider, "student", "");

        assertThat(sources.isSuppressed(course.workspace(), "team.board", course.item()))
                .isTrue();
        assertThat(export("team_item_version", student))
                .singleElement()
                .satisfies(record -> assertThat(record.path("id").asString()).isEqualTo(mine.toString()));
        assertThat(export("team_context", student))
                .singleElement()
                .satisfies(record -> assertThat(record.path("text").asString()).isEqualTo("My note"));
    }

    @Test
    void shouldListThePersonsVersionsAndNotesAndNeverTheCapturedWork() {
        UUID mine = submit(course, student);
        submit(course, classmate);

        assertThat(export("team_item_version", student)).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(mine.toString());
            assertThat(record.path("title").asString()).isEqualTo("Cup return");
        });
        assertThat(export("team_context", student))
                .singleElement()
                .satisfies(record -> assertThat(record.path("text").asString()).isEqualTo("My note"));
        assertThat(export("team_snapshot", student))
                .singleElement()
                .satisfies(record -> assertThat(record.propertyNames())
                        .containsExactlyInAnyOrder(
                                "id",
                                "workspace_id",
                                "version_id",
                                "snapshot_key",
                                "role",
                                "entry_route",
                                "media_type",
                                "content_sha256",
                                "source_key"));
        assertThat(export("team_element", student))
                .singleElement()
                .satisfies(record -> assertThat(record.propertyNames())
                        .containsExactlyInAnyOrder("id", "workspace_id", "snapshot_id", "element_id", "kind"));
    }

    @Test
    void shouldEraseAVersionSubmittedAfterThePreviewAndChangeNothingWhenRunAgain() {
        var frozen = select(student);
        UUID late = submit(course, student);

        long first = erase(frozen, student);
        long again = erase(frozen, student);

        // The note and the version count; the captured work stays with the team.
        assertThat(first).isEqualTo(2);
        assertThat(again).isZero();
        assertThat(version(late)).containsEntry("state", "AVAILABLE").containsEntry("submitted_by", null);
        assertThat(notes(late)).isZero();
        assertThat(work(late)).isEqualTo(2);
    }

    @Test
    void shouldSelectAndChangeNothingForAnotherPersonOrAPersonWithoutAnAccount() {
        UUID mine = submit(course, student);
        long outsider = account(Account.Status.ACTIVE);

        for (PersonScope person : List.of(scope(outsider), new PersonScope(null, List.of(), List.of()))) {
            for (PersonDataContributor store : catalog.contributors()) {
                var selected = store.select(person);
                assertThat(selected.rows()).isEmpty();
                assertThat(transactions.<Long>execute(status -> store.erase(selected, person)))
                        .isZero();
            }
        }
        assertThat(version(mine)).containsEntry("state", "AVAILABLE").containsEntry("submitted_by", student);
        assertThat(notes(mine)).isOne();
        assertThat(work(mine)).isEqualTo(2);
    }

    /** Only the account's own store beside the new ones: the question is about a request that lacks those. */
    @Test
    void shouldCompleteARequestAdmittedBeforeTheStoresWereAdded() {
        personData = TestErasure.of(beans)
                .only("team_context", "team_item_version", "team_snapshot", "team_element", "account")
                .build();
        UUID mine = submit(course, student);

        UUID request = eraseThroughARequest(student, true);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(version(mine)).containsEntry("state", "AVAILABLE").containsEntry("submitted_by", null);
        assertThat(notes(mine)).isZero();
    }

    /**
     * Holds the first version as a writer does, starts the erasure, and while it waits takes the second version too. An
     * erasure that held the second one there would deadlock with that writer.
     */
    @Test
    void shouldHoldNoLaterVersionWhileAnErasureWaits() throws Exception {
        long order = Unique.id();
        UUID first = new UUID(order, 1);
        UUID second = new UUID(order, 2);
        // Written in the other order, so a scan reaches the second one first.
        submit(second, course, student);
        submit(first, course, student);
        var frozen = select(student);
        var writer = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM team_item_version WHERE id = ? FOR SHARE", first));
        var erasing = CompletableFuture.runAsync(() -> erase(frozen, student), Thread::startVirtualThread);

        writer.commitAfter(erasing, () -> {
            assertThat(erasing).as("the erasure waits for the writer").isNotDone();
            transactions.executeWithoutResult(status ->
                    jdbc.queryForList("SELECT id FROM team_item_version WHERE id = ? FOR SHARE NOWAIT", second));
        });
        erasing.get(20, TimeUnit.SECONDS);

        assertThat(List.of(version(first), version(second)))
                .allSatisfy(kept -> assertThat(kept).containsEntry("submitted_by", null));
    }

    /** The notes go while the submitter still finds them, and both stores run before a membership or decision goes. */
    @Test
    void shouldRunTheNoteAndVersionStoresBeforeEveryOtherTeamStore() {
        assertThat(Stream.concat(catalog.contributors().stream(), teams.contributors().stream())
                        .sorted(Comparator.comparingInt(PersonDataContributor::getOrder))
                        .map(PersonDataContributor::store))
                .startsWith("team_context", "team_item_version", "project_team_member");
    }

    private Board board(String slug) {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                slug + "-" + UUID.randomUUID().toString().substring(0, 8)));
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
        return new Board(id, team, item);
    }

    private long account(Account.Status status) {
        return Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
    }

    /** A version with its title, one snapshot, one element and a note. */
    private UUID submit(Board board, long by) {
        UUID version = UUID.randomUUID();
        submit(version, board, by);
        return version;
    }

    private void submit(UUID version, Board board, long by) {
        UUID snapshot = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by,"
                            + " submitted_at, request_key, state, expires_at, title) VALUES (?, ?, ?,"
                            + " (SELECT coalesce(max(sequence_number), 0) + 1 FROM team_item_version WHERE item_id = ?),"
                            + " ?, now(), gen_random_uuid(), 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                    version,
                    board.workspace(),
                    board.item(),
                    board.item(),
                    by);
            jdbc.update(
                    "INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,"
                            + " media_type, content_sha256, source_how, limitations, source_key)"
                            + " VALUES (?, ?, ?, 'board', 'MAIN', 'PLUGIN_CAPTURE', 'board'::bytea, 'application/json',"
                            + " encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED', '[]', gen_random_uuid())",
                    snapshot,
                    board.workspace(),
                    version);
            jdbc.update(
                    "INSERT INTO team_element(id, workspace_id, snapshot_id, element_id, kind, label, text,"
                            + " first_line, last_line) VALUES (gen_random_uuid(), ?, ?, 'e1', 'cell', 'A cell',"
                            + " 'A line', 1, 1)",
                    board.workspace(),
                    snapshot);
            jdbc.update(
                    "INSERT INTO team_context(id, workspace_id, version_id, text, shared_with_review)"
                            + " VALUES (gen_random_uuid(), ?, ?, 'My note', false)",
                    board.workspace(),
                    version);
        });
    }

    private void end(UUID version, String state) {
        jdbc.update("UPDATE team_item_version SET state = ?, title = NULL WHERE id = ?", state, version);
    }

    private Map<String, @Nullable Object> version(UUID id) {
        return jdbc.queryForMap("SELECT state, submitted_by, title FROM team_item_version WHERE id = ?", id);
    }

    /** The snapshots and elements of the version: the captured work. */
    private long work(UUID version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT (SELECT count(*) FROM team_snapshot WHERE version_id = ?)"
                        + " + (SELECT count(*) FROM team_element e JOIN team_snapshot s ON s.id = e.snapshot_id"
                        + " WHERE s.version_id = ?)",
                Long.class,
                version,
                version));
    }

    private long sourceKeys(UUID version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(source_key) FROM team_snapshot WHERE version_id = ?", Long.class, version));
    }

    private long notes(UUID version) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_context WHERE version_id = ?", Long.class, version));
    }

    private Map<String, PersonDataContributor> stores() {
        return catalog.contributors().stream()
                .collect(Collectors.toMap(PersonDataContributor::store, Function.identity()));
    }

    private List<JsonNode> export(String name, long account) {
        PersonDataContributor store = Objects.requireNonNull(stores().get(name));
        return store.export(store.select(scope(account)), scope(account));
    }

    private Map<String, PersonDataSelection> select(long account) {
        return catalog.contributors().stream()
                .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(scope(account))));
    }

    private long erase(Map<String, PersonDataSelection> frozen, long account) {
        return catalog.contributors().stream()
                .sorted(Comparator.comparingInt(PersonDataContributor::getOrder))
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
