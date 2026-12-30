package de.tum.cit.aet.hephaestus.reviews.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.BasisToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.spi.BoardElements;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedWorkSource;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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

/**
 * Admission names the element that each citation of a captured board version cites, from the stored document. One citation
 * names exactly one element, or the candidate is refused.
 */
class BoardCitationVerifierIntegrationTest extends BaseIntegrationTest {

    private static final ItemKind BOARD = new ItemKind("design.board");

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
    private BoardCitationVerifier verifier;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private BoardElements elements;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private Workspace course;
    private long student;
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace();
        student = member(course);
    }

    @Test
    void shouldAnchorACitationInsideOneElementToThatElement() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");

        var verdict = verify(check(submitted, List.of(cite(0, sticky.firstLine(), sticky.lastLine()))));

        assertThat(verdict.refusals()).isEmpty();
        assertThat(verdict.anchors())
                .containsExactlyEntriesOf(Map.of(
                        0,
                        new ElementAnchor(
                                submitted.versionId().toString(), "main", "1:1", sticky.kind(), sticky.label())));
    }

    @Test
    void shouldAnchorTwoCitationsOnTwoElementsEachToItsOwnElement() {
        var submitted = submit(null, VERSION_1);
        var section = element(submitted, "10:1");
        var sticky = element(submitted, "1:1");

        var verdict = verify(check(
                submitted,
                List.of(
                        cite(0, section.firstLine(), section.firstLine()),
                        cite(1, sticky.lastLine(), sticky.lastLine()))));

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

        var verdict = verify(check(submitted, List.of(cite(0, section.firstLine(), sticky.lastLine()))));

        assertUnresolved(verdict, 0);
    }

    @Test
    void shouldRefuseACitationOutsideEveryElement() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");

        var verdict = verify(check(submitted, List.of(cite(0, sticky.lastLine() + 1, sticky.lastLine() + 1))));

        assertUnresolved(verdict, 0);
    }

    @Test
    void shouldRefuseTheWholeCandidateWhenOneOfItsCitationsNamesNoElement() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");

        var verdict = verify(check(
                submitted,
                List.of(
                        cite(0, sticky.firstLine(), sticky.firstLine()),
                        cite(1, sticky.lastLine() + 1, sticky.lastLine() + 1))));

        assertUnresolved(verdict, 1);
        assertThat(verdict.anchors()).isEmpty();
    }

    @Test
    void shouldRefuseACitationWhosePathNamesAnotherSnapshotOrSource() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");
        var otherKey = new CitationToCheck(
                0,
                CapturedWorkSource.ELEMENTS.value(),
                "context/snapshot/other.txt",
                CitationSide.NEW,
                null,
                sticky.firstLine(),
                sticky.lastLine(),
                "Return the cup");
        var otherPath = new CitationToCheck(
                1,
                CapturedWorkSource.ELEMENTS.value(),
                "context/supporting/main.txt",
                CitationSide.NEW,
                null,
                sticky.firstLine(),
                sticky.lastLine(),
                "Return the cup");
        var otherSource = new CitationToCheck(
                2,
                "design.work.supporting",
                "context/snapshot/main.txt",
                CitationSide.NEW,
                null,
                sticky.firstLine(),
                sticky.lastLine(),
                "Return the cup");

        var verdict = verify(check(submitted, List.of(otherKey, otherPath, otherSource)));

        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::index, CitationRefusal::reason)
                .containsExactly(
                        tuple(0, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED),
                        tuple(1, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED),
                        tuple(2, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED));
    }

    @Test
    void shouldKeepTheLabelOfItsOwnVersionWhenALaterVersionRenamesTheElement() {
        var first = submit(null, VERSION_1);
        var second = submit(first.boardId(), VERSION_2);
        var renamedFrom = element(first, "10:1");
        var renamedTo = element(second, "10:1");
        assertThat(renamedTo.label()).isNotEqualTo(renamedFrom.label());

        var verdict = verify(check(first, List.of(cite(0, renamedFrom.firstLine(), renamedFrom.firstLine()))));

        assertThat(verdict.refusals()).isEmpty();
        assertThat(verdict.anchors().get(0))
                .isEqualTo(new ElementAnchor(
                        first.versionId().toString(), "main", "10:1", renamedFrom.kind(), renamedFrom.label()));
    }

    @Test
    void shouldNeedNoElementForACandidateWithoutCitations() {
        var submitted = submit(null, VERSION_1);
        owner.update("DELETE FROM captured_version WHERE id = ?", submitted.versionId());

        var verdict = verify(check(submitted, List.of()));

        assertThat(verdict.refusals()).isEmpty();
        assertThat(verdict.anchors()).isEmpty();
    }

    @Test
    void shouldRefuseAChangeBasisOnABoard() {
        var submitted = submit(null, VERSION_1);
        var sticky = element(submitted, "1:1");

        var verdict = verify(new CitationCheck(
                id(course),
                ref(submitted),
                version(submitted),
                null,
                evidence(),
                List.of(cite(0, sticky.firstLine(), sticky.firstLine())),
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
        var citation = cite(0, sticky.firstLine(), sticky.firstLine());
        owner.update("DELETE FROM captured_version WHERE id = ?", submitted.versionId());

        var verdict = verify(check(submitted, List.of(citation)));

        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::reason)
                .containsExactly(CandidateRefusal.SOURCE_UNAVAILABLE);
    }

    @Test
    void shouldRefuseAVersionOfAnotherBoard() {
        var mine = submit(null, VERSION_1);
        var other = submit(null, VERSION_1);
        var sticky = element(other, "1:1");

        var verdict = verify(new CitationCheck(
                id(course),
                ref(mine),
                version(other),
                null,
                evidence(),
                List.of(cite(0, sticky.firstLine(), sticky.firstLine())),
                List.of()));

        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::reason)
                .containsExactly(CandidateRefusal.SOURCE_UNAVAILABLE);
    }

    private CitationVerdict verify(CitationCheck check) {
        return verifier.prepare(check.item(), check.version()).apply(check);
    }

    private static void assertUnresolved(CitationVerdict verdict, int index) {
        assertThat(verdict.anchors()).isEmpty();
        assertThat(verdict.refusals())
                .extracting(CitationRefusal::index, CitationRefusal::reason)
                .containsExactly(tuple(index, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED));
    }

    /** A stored version and the board that holds it. */
    private record Submitted(long boardId, long itemId, UUID versionId) {}

    private BoardElements.ElementSpan element(Submitted submitted, String elementId) {
        return elements.elements(id(course), submitted.boardId(), BOARD, submitted.versionId()).stream()
                .filter(element -> element.elementId().equals(elementId))
                .findFirst()
                .orElseThrow();
    }

    private static CitationToCheck cite(int index, int startLine, int endLine) {
        return new CitationToCheck(
                index,
                CapturedWorkSource.ELEMENTS.value(),
                "context/snapshot/main.txt",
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
        return new EvidenceDirectory("inputs/", Path.of("/tmp/board-citation-test"));
    }

    private static ItemVersion version(Submitted submitted) {
        return new ItemVersion(submitted.versionId().toString(), null);
    }

    private ItemRef ref(Submitted submitted) {
        return new ItemRef(id(course), submitted.itemId(), BOARD, submitted.boardId(), null, null);
    }

    /** A new version of {@code boardId}, or of a new board when it is null. */
    private Submitted submit(@Nullable Long boardId, String document) {
        long board = boardId == null ? BoardRows.board(id(course)) : boardId;
        long item = boardId == null
                ? boards.item(course, board)
                : Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT id FROM item WHERE workspace_id = ? AND kind = 'design.board' AND source_id = ?",
                        Long.class,
                        id(course),
                        board));
        return new Submitted(board, item, boards.versionOf(course, board, student, document));
    }

    private Workspace workspace() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "anchors-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET board_reviews_enabled = true WHERE id = ?", workspace.getId());
        return workspace;
    }

    private long member(Workspace workspace) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        return account;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
