package de.tum.cit.aet.hephaestus.work.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * A review pins a submitted team version by its id and captures it from the rows that this server stores. Every
 * version it may not pin is the same refusal, whatever the reason.
 */
class TeamItemSourceIntegrationTest extends BaseIntegrationTest {

    private static final ItemKind BOARD = new ItemKind("team.board");
    private static final String MAIN = "inputs/context/snapshot/main.txt";

    /** A board that holds everything that was selected: one sticky, no limitation. */
    private static final String WHOLE_BOARD = """
            {"normalizer":"figma-selection/1","elements":[\
            {"id":"1:1","kind":"sticky","parent":null,"text":"Return the cup at any counter"}],"limitations":[]}""";

    @Autowired
    private TeamItemSource source;

    @Autowired
    private TeamSubmissions submissions;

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
    private UUID team;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        student = member(course);
        team = team(course, student);
    }

    @Test
    void shouldPinAnAvailableVersionByItsIdWithNoConnectionPersonOrContent() {
        var submitted = submit(course, team, student, document("figma-v1.json"));

        var pinned = source.pin(ref(course, submitted), version(submitted));

        assertThat(pinned.version())
                .isEqualTo(new ItemVersion(submitted.versionId().toString(), null));
        assertThat(pinned.integration()).isNull();
        assertThat(pinned.roles()).isEmpty();
        assertThat(pinned.state()).containsExactlyInAnyOrderEntriesOf(Map.of("sequence", "1", "kind", "team.board"));
        assertThat(pinned.label().title()).isEqualTo("Team board").doesNotContain("Cup return");
    }

    @Test
    void shouldCaptureTheMainSnapshotAsItsStoredElementsAtTheirLines() {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        var pinned = source.pin(ref(course, submitted), version(submitted));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null));

        assertThat(new String(Objects.requireNonNull(capture.files().get(MAIN)), StandardCharsets.UTF_8))
                .isEqualTo(storedText(submitted.versionId()));
        assertThat(capture.citableTexts()).singleElement().satisfies(text -> {
            assertThat(text.source()).isEqualTo("team.work.elements");
            assertThat(text.path()).isEqualTo("context/snapshot/main.txt");
            assertThat(text.stagedPath()).isEqualTo(MAIN);
        });
        assertThat(capture.immutableIdentities())
                .containsEntry(TeamItemSource.ELEMENTS, submitted.versionId().toString());
        assertThat(capture.contentStates()).containsEntry(TeamItemSource.ELEMENTS, SourceContentState.NON_EMPTY);
    }

    /**
     * Beside the text, the capture stages the board for scripts: each element at the lines that its stored row holds,
     * marked as derived, and named by no citable text.
     */
    @Test
    void shouldStageTheBoardForScriptsAtTheStoredLinesOfEachElement() {
        var submitted = submit(course, team, student, document("figma-v1.json"));

        var capture = capture(submitted, TeamItemSource.ELEMENTS);

        assertThat(capture.derivedForScripts()).containsExactly(TeamItemSource.BOARD_PATH);
        assertThat(capture.citableTexts()).extracting(text -> text.stagedPath()).containsExactly(MAIN);
        var board = JsonMapper.builder()
                .build()
                .readTree(Objects.requireNonNull(capture.files().get(TeamItemSource.BOARD_PATH)));
        assertThat(board.path("text").stringValue()).isEqualTo("snapshot/main.txt");
        var stored = jdbc.queryForList(
                "SELECT e.element_id, e.first_line, e.last_line FROM team_element e"
                        + " JOIN team_snapshot s ON s.id = e.snapshot_id"
                        + " WHERE s.version_id = ? AND s.role = 'MAIN' ORDER BY e.first_line",
                submitted.versionId());
        assertThat(board.path("elements")
                        .valueStream()
                        .map(element -> List.<Object>of(
                                element.path("id").stringValue(),
                                element.path("firstLine").intValue(),
                                element.path("lastLine").intValue()))
                        .toList())
                .containsExactlyInAnyOrderElementsOf(stored.stream()
                        .map(row -> List.<Object>of(row.get("element_id"), row.get("first_line"), row.get("last_line")))
                        .toList());
        assertThat(board.path("elements")
                        .valueStream()
                        .filter(element -> element.path("id").stringValue().equals("10:6"))
                        .findFirst()
                        .orElseThrow()
                        .path("to")
                        .toString())
                .isEqualTo("{\"end\":\"free\"}");
        assertThat(board.path("limitations").toString())
                .isEqualTo("[{\"code\":\"HIDDEN\",\"count\":1},{\"code\":\"NOT_CAPTURED\",\"count\":1}]");
    }

    @Test
    void shouldCaptureASnapshotThatHeldBackPartOfTheSelectionAsPartial() {
        var submitted = submit(course, team, student, document("figma-v1.json"));

        var capture = capture(submitted, TeamItemSource.ELEMENTS);

        assertThat(capture.completeness()).containsEntry(TeamItemSource.ELEMENTS, SourceCompleteness.PARTIAL);
        assertThat(capture.captureLimitations().get(TeamItemSource.ELEMENTS))
                .containsExactlyInAnyOrder("HIDDEN", "NOT_CAPTURED");
    }

    @Test
    void shouldCaptureASnapshotThatHoldsTheWholeSelectionAsComplete() {
        var submitted = submit(course, team, student, WHOLE_BOARD.getBytes(StandardCharsets.UTF_8));

        var capture = capture(submitted, TeamItemSource.ELEMENTS);

        assertThat(capture.completeness()).containsEntry(TeamItemSource.ELEMENTS, SourceCompleteness.COMPLETE);
        assertThat(capture.captureLimitations()).doesNotContainKey(TeamItemSource.ELEMENTS);
        assertThat(new String(Objects.requireNonNull(capture.files().get(MAIN)), StandardCharsets.UTF_8))
                .isEqualTo("Sticky note: Return the cup at any counter\n");
    }

    @Test
    void shouldCaptureNoSupportingMaterialAsACompleteEmptySource() {
        var submitted = submit(course, team, student, document("figma-v1.json"));

        var capture = capture(submitted, TeamItemSource.SUPPORTING);

        assertThat(capture.files()).isEmpty();
        assertThat(capture.completeness()).containsEntry(TeamItemSource.SUPPORTING, SourceCompleteness.COMPLETE);
        assertThat(capture.contentStates()).containsEntry(TeamItemSource.SUPPORTING, SourceContentState.EMPTY);
        assertThat(capture.stateOverrides()).isEmpty();
    }

    @Test
    void shouldReadOnlyStoredRowsAndWriteNothingWhenItPinsAndCaptures() {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        var before = counts();

        capture(submitted, TeamItemSource.ELEMENTS);

        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void shouldGiveTheItemRecordOfTheVersionWithoutItsContent() throws IOException {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        var pinned = source.pin(ref(course, submitted), version(submitted));

        var record = source.record(pinned, Map.of());

        assertThat(record.path("versionId").asString())
                .isEqualTo(submitted.versionId().toString());
        assertThat(record.path("sequence").asInt()).isOne();
        assertThat(record.toString()).doesNotContain("Cup return");
        try (var schema = new ClassPathResource("contracts/items/team/board.schema.json").getInputStream()) {
            assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                            .getSchema(schema)
                            .validate(record))
                    .isEmpty();
        }
    }

    @Test
    void shouldRefuseAWithdrawnVersion() {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", submitted.versionId());

        assertRemoved(() -> source.pin(ref(course, submitted), version(submitted)));
    }

    @Test
    void shouldRefuseAVersionPastItsExpiryDate() {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        jdbc.update(
                "UPDATE team_item_version SET expires_at = ? WHERE id = ?",
                OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1),
                submitted.versionId());

        assertRemoved(() -> source.pin(ref(course, submitted), version(submitted)));
    }

    @Test
    void shouldRefuseAVersionOfARemovedItem() {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ?", submitted.itemId());

        assertRemoved(() -> source.pin(ref(course, submitted), version(submitted)));
        assertThat(source.permits(ref(course, submitted), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
    }

    @Test
    void shouldRefuseAVersionOfARemovedTeam() {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);

        assertRemoved(() -> source.pin(ref(course, submitted), version(submitted)));
    }

    @Test
    void shouldRefuseAVersionOfAnotherItemOfTheSameTeam() {
        var named = submit(course, team, student, document("figma-v1.json"));
        var other = submit(course, team, student, document("figma-v2.json"));

        assertRemoved(() -> source.pin(ref(course, named), version(other)));
    }

    @Test
    void shouldRefuseAVersionOfAnotherWorkspace() {
        var otherCourse = workspace("other-course");
        long otherStudent = member(otherCourse);
        var elsewhere = submit(otherCourse, team(otherCourse, otherStudent), otherStudent, document("figma-v1.json"));
        var here = submit(course, team, student, document("figma-v1.json"));

        assertRemoved(() -> source.pin(ref(course, here), version(elsewhere)));
        assertRemoved(() -> source.pin(
                new ItemRef(id(course), productItem(otherCourse, elsewhere), BOARD, elsewhere.itemId(), null, null),
                version(elsewhere)));
    }

    @Test
    void shouldRefuseTheItemWithoutANamedVersionOrWithAnotherSpellingOfIt() {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        var ref = ref(course, submitted);

        assertRemoved(() -> source.pin(ref, null));
        assertRemoved(() ->
                source.pin(ref, new ItemVersion(submitted.versionId().toString().toUpperCase(Locale.ROOT), null)));
        assertRemoved(
                () -> source.pin(ref, new ItemVersion(submitted.versionId().toString(), "base")));
        assertRemoved(() -> source.pin(ref, new ItemVersion("not-a-version", null)));
    }

    @Test
    void shouldRefuseAVersionOfAnItemStoredAsAnotherKind() {
        long model = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.model', now()) RETURNING id",
                Long.class,
                id(course),
                team));
        var version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days')",
                version,
                id(course),
                model,
                student);
        var ref = new ItemRef(id(course), 1, BOARD, model, null, null);

        assertRemoved(() -> source.pin(ref, new ItemVersion(version.toString(), null)));
        assertThat(source.permits(ref, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
    }

    @Test
    void shouldRefuseAVersionIdWithSurroundingSpace() {
        var submitted = submit(course, team, student, document("figma-v1.json"));

        assertRemoved(
                () -> source.pin(ref(course, submitted), new ItemVersion(" " + submitted.versionId() + " ", null)));
    }

    @Test
    void shouldRefuseToCaptureAVersionThatEndedAfterItsPin() {
        var submitted = submit(course, team, student, document("figma-v1.json"));
        var pinned = source.pin(ref(course, submitted), version(submitted));
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", submitted.versionId());

        assertRemoved(() -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldPermitAStandingItemOfItsKindOnly() {
        var submitted = submit(course, team, student, document("figma-v1.json"));

        assertThat(source.permits(ref(course, submitted), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isTrue();
        assertThat(source.permits(
                        new ItemRef(
                                id(course),
                                productItem(course, submitted),
                                new ItemKind("team.model"),
                                submitted.itemId(),
                                null,
                                null),
                        SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
    }

    private CaptureContribution capture(Submitted submitted, SourceKind kind) {
        ItemSnapshot pinned = source.pin(ref(course, submitted), version(submitted));
        return source.capture(pinned, ItemSource.recordRequest(kind, null));
    }

    /** The elements' text as the submission stored it, one line each. */
    private String storedText(UUID versionId) {
        return String.join(
                "",
                jdbc.queryForList(
                        "SELECT e.text || chr(10) FROM team_element e JOIN team_snapshot s ON s.id = e.snapshot_id"
                                + " WHERE s.version_id = ? AND s.role = 'MAIN' ORDER BY e.first_line",
                        String.class,
                        versionId));
    }

    private List<Long> counts() {
        return List.of(count("team_item"), count("team_item_version"), count("team_snapshot"), count("team_element"));
    }

    private long count(String table) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE workspace_id = ?", Long.class, course.getId()));
    }

    private static void assertRemoved(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.ITEM_REMOVED));
    }

    private static ItemVersion version(Submitted submitted) {
        return new ItemVersion(submitted.versionId().toString(), null);
    }

    private ItemRef ref(Workspace workspace, Submitted submitted) {
        return new ItemRef(id(workspace), productItem(workspace, submitted), BOARD, submitted.itemId(), null, null);
    }

    /** The item record that the submission registered for the team item, which reviews name. */
    private long productItem(Workspace workspace, Submitted submitted) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id = ? AND kind = 'team.board' AND source_id = ?",
                Long.class,
                id(workspace),
                submitted.itemId()));
    }

    private Submitted submit(Workspace workspace, UUID teamId, long account, byte[] document) {
        return submissions.submit(
                new Sender(id(workspace), teamId, account),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(null, BOARD, "figma-selection/1", document, "Cup return", null, null, null),
                UUID.randomUUID());
    }

    private static byte[] document(String fixture) {
        try {
            return new ClassPathResource("team-review/" + fixture).getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Workspace workspace(String name) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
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
