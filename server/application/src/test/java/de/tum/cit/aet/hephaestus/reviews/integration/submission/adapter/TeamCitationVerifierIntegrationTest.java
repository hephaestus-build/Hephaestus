package de.tum.cit.aet.hephaestus.reviews.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.BasisToCheck;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationRefusal;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.work.integration.submission.adapter.TeamItemSource;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Admission names the element that each citation of a submitted team version cites, from the stored rows. One citation
 * names exactly one element, or the candidate is refused.
 */
class TeamCitationVerifierIntegrationTest extends BaseIntegrationTest {

    private static final ItemKind BOARD = new ItemKind("team.board");

    private static final String VERSION_1 = """
            {"normalizer":"figma-selection/1","elements":[\
            {"id":"10:1","kind":"section","parent":null,"name":"Refill journey"},\
            {"id":"1:1","kind":"sticky","parent":null,"text":"Return the cup at any counter"}],"limitations":[]}""";

    /** Version 1 with the section renamed. */
    private static final String VERSION_2 = """
            {"normalizer":"figma-selection/1","elements":[\
            {"id":"10:1","kind":"section","parent":null,"name":"Return journey"},\
            {"id":"1:1","kind":"sticky","parent":null,"text":"Return the cup at any counter"}],"limitations":[]}""";

    @Autowired
    private TeamCitationVerifier verifier;

    @Autowired
    private TeamSubmissions submissions;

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
    private UUID team;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace();
        student = member(course);
        team = team(course, student);
    }

    @Test
    void shouldAnchorACitationInsideOneElementToThatElement() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");

        var verdict =
                verifier.verify(check(submitted, List.of(cite(0, sticky, sticky.firstLine(), sticky.lastLine()))));

        assertThat(verdict.refusals()).isEmpty();
        assertThat(verdict.anchors())
                .containsExactlyEntriesOf(Map.of(
                        0,
                        new ElementAnchor(
                                submitted.versionId().toString(),
                                sticky.snapshotKey(),
                                "1:1",
                                sticky.kind(),
                                sticky.label())));
    }

    @Test
    void shouldAnchorTwoCitationsOnTwoElementsEachToItsOwnElement() {
        var submitted = submit(null, VERSION_1);
        var section = element(submitted, "10:1");
        var sticky = element(submitted, "1:1");

        var verdict = verifier.verify(check(
                submitted,
                List.of(
                        cite(0, section, section.firstLine(), section.firstLine()),
                        cite(1, sticky, sticky.lastLine(), sticky.lastLine()))));

        assertThat(verdict.refusals()).isEmpty();
        assertThat(verdict.anchors().get(0))
                .extracting(ElementAnchor::elementId)
                .isEqualTo("10:1");
        assertThat(verdict.anchors().get(1))
                .extracting(ElementAnchor::elementId)
                .isEqualTo("1:1");
    }

    @Test
    void shouldRefuseACitationAcrossTwoElements() {
        var submitted = submit(null, VERSION_1);
        var section = element(submitted, "10:1");
        var sticky = element(submitted, "1:1");

        var verdict =
                verifier.verify(check(submitted, List.of(cite(0, section, section.firstLine(), sticky.lastLine()))));

        assertUnresolved(verdict, 0);
    }

    @Test
    void shouldRefuseACitationOutsideEveryElement() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");

        var verdict = verifier.verify(
                check(submitted, List.of(cite(0, sticky, sticky.lastLine() + 1, sticky.lastLine() + 1))));

        assertUnresolved(verdict, 0);
    }

    @Test
    void shouldRefuseTheWholeCandidateWhenOneOfItsCitationsNamesNoElement() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");

        var verdict = verifier.verify(check(
                submitted,
                List.of(
                        cite(0, sticky, sticky.firstLine(), sticky.firstLine()),
                        cite(1, sticky, sticky.lastLine() + 1, sticky.lastLine() + 1))));

        assertUnresolved(verdict, 1);
        assertThat(verdict.anchors()).isEmpty();
    }

    @Test
    void shouldRefuseACitationWhosePathNamesAnotherSnapshotOrSource() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");
        var otherKey = new CitationToCheck(
                0,
                TeamItemSource.ELEMENTS.value(),
                "context/snapshot/other.txt",
                CitationSide.NEW,
                null,
                sticky.firstLine(),
                sticky.lastLine(),
                "Return the cup");
        var supportingPath = new CitationToCheck(
                1,
                TeamItemSource.ELEMENTS.value(),
                "context/supporting/" + sticky.snapshotKey() + ".txt",
                CitationSide.NEW,
                null,
                sticky.firstLine(),
                sticky.lastLine(),
                "Return the cup");
        var supportingSource = new CitationToCheck(
                2,
                TeamItemSource.SUPPORTING.value(),
                "context/snapshot/" + sticky.snapshotKey() + ".txt",
                CitationSide.NEW,
                null,
                sticky.firstLine(),
                sticky.lastLine(),
                "Return the cup");

        var verdict = verifier.verify(check(submitted, List.of(otherKey, supportingPath, supportingSource)));

        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::index, CitationRefusal::reason)
                .containsExactly(
                        tuple(0, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED),
                        tuple(1, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED),
                        tuple(2, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED));
    }

    @Test
    void shouldAnchorASupportingCitationOnlyThroughTheSupportingPath() {
        // A version's snapshots are written in the transaction that writes the version.
        var stored = Objects.requireNonNull(transactions.execute(status -> mainAndSupporting()));
        var supportingPath = new CitationToCheck(
                0,
                TeamItemSource.SUPPORTING.value(),
                "context/supporting/notes.txt",
                CitationSide.NEW,
                null,
                1,
                1,
                "x");
        var mainPathForSupporting = new CitationToCheck(
                0, TeamItemSource.SUPPORTING.value(), "context/snapshot/notes.txt", CitationSide.NEW, null, 1, 1, "x");
        var mainSourceForSupporting = new CitationToCheck(
                0, TeamItemSource.ELEMENTS.value(), "context/snapshot/notes.txt", CitationSide.NEW, null, 1, 1, "x");

        var resolved = verifier.verify(stored.check(List.of(supportingPath)));

        assertThat(resolved.refusals()).isEmpty();
        assertThat(resolved.anchors())
                .containsExactlyEntriesOf(
                        Map.of(0, new ElementAnchor(stored.version().toString(), "notes", "s1", "note", "A note")));
        assertUnresolved(verifier.verify(stored.check(List.of(mainPathForSupporting))), 0);
        assertUnresolved(verifier.verify(stored.check(List.of(mainSourceForSupporting))), 0);
    }

    @Test
    void shouldKeepTheLabelOfItsOwnVersionWhenALaterVersionRenamesTheElement() {
        var first = submit(null, VERSION_1);
        var second = submit(first.itemId(), VERSION_2);
        var renamedFrom = element(first, "10:1");
        var renamedTo = element(second, "10:1");
        assertThat(renamedTo.label()).isNotEqualTo(renamedFrom.label());

        var verdict = verifier.verify(
                check(first, List.of(cite(0, renamedFrom, renamedFrom.firstLine(), renamedFrom.firstLine()))));

        assertThat(verdict.refusals()).isEmpty();
        assertThat(verdict.anchors().get(0))
                .isEqualTo(new ElementAnchor(
                        first.versionId().toString(),
                        renamedFrom.snapshotKey(),
                        "10:1",
                        renamedFrom.kind(),
                        renamedFrom.label()));
    }

    @Test
    void shouldReadNoElementForACandidateWithoutCitations() {
        var submitted = submit(null, VERSION_1);
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", submitted.versionId());

        var verdict = verifier.verify(check(submitted, List.of()));

        assertThat(verdict.refusals()).isEmpty();
        assertThat(verdict.anchors()).isEmpty();
    }

    @Test
    void shouldRefuseAChangeBasisOnTeamWork() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");

        var verdict = verifier.verify(new CitationCheck(
                id(course),
                ref(submitted),
                version(submitted),
                null,
                evidence(),
                List.of(cite(0, sticky, sticky.firstLine(), sticky.firstLine())),
                List.of(new BasisToCheck(0, "introduced", 0, null))));

        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::reason)
                .containsExactly(CandidateRefusal.BASIS_REVISION_UNSUPPORTED);
    }

    @Test
    void shouldRefuseEveryCitationOfAVersionThatEndedBeforeAdmission() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");
        var citation = cite(0, sticky, sticky.firstLine(), sticky.firstLine());
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", submitted.versionId());

        var verdict = verifier.verify(check(submitted, List.of(citation)));

        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::reason)
                .containsExactly(CandidateRefusal.SOURCE_UNAVAILABLE);
    }

    @Test
    void shouldRefuseAVersionOfAnotherItemOfTheSameTeam() {
        var mine = submit(null, VERSION_1);
        var other = submit(null, VERSION_1);
        var sticky = element(other, "1:1");

        var verdict = verifier.verify(new CitationCheck(
                id(course),
                ref(mine),
                version(other),
                null,
                evidence(),
                List.of(cite(0, sticky, sticky.firstLine(), sticky.firstLine())),
                List.of()));

        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::reason)
                .containsExactly(CandidateRefusal.SOURCE_UNAVAILABLE);
    }

    private static void assertUnresolved(CitationVerdict verdict, int index) {
        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::index, CitationRefusal::reason)
                .containsExactly(tuple(index, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED));
    }

    /** A version with a main snapshot "board" and a supporting snapshot "notes", one element each on line 1. */
    private Fixture mainAndSupporting() {
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.board', now()) RETURNING id",
                Long.class,
                id(course),
                team));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days')",
                version,
                id(course),
                item,
                student);
        snapshot(version, "board", "MAIN", "m1", "sticky", "A sticky");
        snapshot(version, "notes", "SUPPORTING", "s1", "note", "A note");
        return new Fixture(item, version);
    }

    private void snapshot(UUID version, String key, String role, String elementId, String kind, String label) {
        UUID snapshot = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,"
                        + " media_type, content_sha256, source_how, limitations) VALUES (?, ?, ?, ?, ?,"
                        + " 'PLUGIN_CAPTURE', 'board'::bytea, 'application/json',"
                        + " encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED', '[]')",
                snapshot,
                id(course),
                version,
                key,
                role);
        jdbc.update(
                "INSERT INTO team_element(id, workspace_id, snapshot_id, element_id, kind, label, text, first_line,"
                        + " last_line) VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, 'A line', 1, 1)",
                id(course),
                snapshot,
                elementId,
                kind,
                label);
    }

    /** A stored version, read through a reference that names its team item. */
    private final class Fixture {
        private final long item;
        private final UUID version;

        Fixture(long item, UUID version) {
            this.item = item;
            this.version = version;
        }

        UUID version() {
            return version;
        }

        CitationCheck check(List<CitationToCheck> citations) {
            return new CitationCheck(
                    id(course),
                    new ItemRef(id(course), item, BOARD, item, null, null),
                    new ItemVersion(version.toString(), null),
                    null,
                    evidence(),
                    citations,
                    List.of());
        }
    }

    private record Stored(String snapshotKey, String kind, String label, int firstLine, int lastLine) {}

    /** The stored element of the version's main snapshot, read as the indexer wrote it. */
    private Stored element(Submitted submitted, String elementId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT s.snapshot_key, e.kind, e.label, e.first_line, e.last_line FROM team_element e"
                        + " JOIN team_snapshot s ON s.id = e.snapshot_id"
                        + " WHERE s.version_id = ? AND s.role = 'MAIN' AND e.element_id = ?",
                (row, n) ->
                        new Stored(row.getString(1), row.getString(2), row.getString(3), row.getInt(4), row.getInt(5)),
                submitted.versionId(),
                elementId));
    }

    private static CitationToCheck cite(int index, Stored element, int startLine, int endLine) {
        return new CitationToCheck(
                index,
                TeamItemSource.ELEMENTS.value(),
                "context/snapshot/" + element.snapshotKey() + ".txt",
                CitationSide.NEW,
                null,
                startLine,
                endLine,
                "cited");
    }

    private CitationCheck check(Submitted submitted, List<CitationToCheck> citations) {
        return new CitationCheck(
                id(course), ref(submitted), version(submitted), null, evidence(), citations, List.of());
    }

    private static EvidenceDirectory evidence() {
        return new EvidenceDirectory("inputs/", Path.of("/tmp/team-citation-test"));
    }

    private static ItemVersion version(Submitted submitted) {
        return new ItemVersion(submitted.versionId().toString(), null);
    }

    private ItemRef ref(Submitted submitted) {
        long productItem = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id = ? AND kind = 'team.board' AND source_id = ?",
                Long.class,
                id(course),
                submitted.itemId()));
        return new ItemRef(id(course), productItem, BOARD, submitted.itemId(), null, null);
    }

    private Submitted submit(@Nullable Long itemId, String document) {
        return submissions.submit(
                new Sender(id(course), team, student),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        itemId,
                        BOARD,
                        "figma-selection/1",
                        document.getBytes(StandardCharsets.UTF_8),
                        "Cup return",
                        null,
                        null),
                UUID.randomUUID());
    }

    private Workspace workspace() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "anchors-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace.getId());
        return workspace;
    }

    private long member(Workspace workspace) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        return account;
    }

    private UUID team(Workspace workspace, long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(workspace));
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(workspace),
                id,
                account);
        return id;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
