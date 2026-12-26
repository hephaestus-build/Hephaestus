package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewBatchService;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemSourceRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Note;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.aopalliance.intercept.MethodInterceptor;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Who may submit a project team's work, what a submission stores, how a retry and a repeat resolve, and what a removal,
 * a leave or an erasure beside a submission leaves behind.
 */
class TeamSubmissionIntegrationTest extends BaseIntegrationTest {

    private static final ItemKind BOARD = new ItemKind("team.board");
    private static final ItemKind MODEL = new ItemKind("team.model");

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private TeamSubmissionRepository submissionRows;

    @Autowired
    private SubmittedVersions versions;

    @Autowired
    private ItemIndexService itemIndex;

    @Autowired
    private ItemSourceRegistry itemSources;

    @Autowired
    private ItemDescriptorRegistry practiceItems;

    @Autowired
    private ReviewBatchService reviewBatches;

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

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private TeamWorkRetentionService retention;

    private Workspace course;
    private Workspace otherCourse;
    private long student;
    private long classmate;
    private UUID team;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        otherCourse = workspace("other-course");
        student = member(course);
        classmate = member(course);
        team = team(course, student, classmate);
    }

    @Test
    void shouldStoreOneImmutableVersionWithItsSnapshotElementsAndNoteWhenAMemberSubmits() {
        var link = URI.create("https://www.figma.com/board/abc/Cups?node-id=10-1");
        var note = new Note("We added the refund step.", true);

        var submitted = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(null, BOARD, "figma-selection/1", document("figma-v1.json"), "Cup return", note, link, null),
                UUID.randomUUID());

        assertThat(submitted.created()).isTrue();
        assertThat(submitted.sequence()).isOne();
        assertThat(Duration.between(submitted.submittedAt(), submitted.expiresAt()))
                .isEqualTo(Duration.ofDays(365));
        var version = row("SELECT * FROM team_item_version WHERE id = ?", submitted.versionId());
        assertThat(version)
                .containsEntry("workspace_id", id(course))
                .containsEntry("item_id", submitted.itemId())
                .containsEntry("sequence_number", 1)
                .containsEntry("submitted_by", student)
                .containsEntry("state", "AVAILABLE")
                .containsEntry("title", "Cup return");
        var item = row("SELECT * FROM team_item WHERE id = ?", submitted.itemId());
        assertThat(item)
                .containsEntry("workspace_id", id(course))
                .containsEntry("team_id", team)
                .containsEntry("kind", "team.board");
        var itemRecord =
                row("SELECT * FROM item WHERE workspace_id = " + id(course) + " AND source_id = ?", submitted.itemId());
        assertThat(itemRecord).containsEntry("kind", "team.board");
        assertThat(itemRecord.get("removed_at")).isNull();
        var snapshot = row("SELECT * FROM team_snapshot WHERE version_id = ?", submitted.versionId());
        assertThat(snapshot)
                .containsEntry("snapshot_key", "main")
                .containsEntry("role", "MAIN")
                .containsEntry("entry_route", "PLUGIN_CAPTURE")
                .containsEntry("media_type", "application/json")
                .containsEntry("normalizer_id", "figma-selection")
                .containsEntry("normalizer_version", 1)
                .containsEntry("normalized_by", "CLIENT")
                .containsEntry("source_how", "MEMBER_SUPPLIED")
                .containsEntry("live_link", link.toString());
        assertThat(snapshot.get("normalized")).isNull();
        assertThat(snapshot.get("preview")).isNull();
        assertThat(snapshot.get("source_revision")).isNull();
        assertThat((byte[]) snapshot.get("content")).isEqualTo(document("figma-v1.json"));
        assertThat(jdbc.queryForList(
                        "SELECT limitations::text FROM team_snapshot WHERE workspace_id = ? AND version_id = ?",
                        String.class,
                        id(course),
                        submitted.versionId()))
                .singleElement()
                .asString()
                .contains("HIDDEN", "NOT_CAPTURED");
        assertThat(row("SELECT * FROM team_context WHERE version_id = ?", submitted.versionId()))
                .containsEntry("text", note.text())
                .containsEntry("shared_with_review", true);
        // The lines of the elements follow one another in the order of the index, from line 1.
        var lines = jdbc.queryForList(
                "SELECT e.element_id, e.text, e.first_line, e.last_line FROM team_element e"
                        + " WHERE e.workspace_id = ? AND e.snapshot_id = ? ORDER BY e.first_line",
                id(course),
                snapshot.get("id"));
        assertThat(lines).hasSize(16);
        int next = 1;
        for (var element : lines) {
            assertThat(element.get("first_line")).isEqualTo(next);
            next += Objects.requireNonNull((String) element.get("text")).split("\n", -1).length;
            assertThat(element.get("last_line")).isEqualTo(next - 1);
        }
        assertThat(lines)
                .extracting(e -> e.get("element_id"), e -> e.get("text"))
                .contains(
                        tuple("10:2/1/1", "Gains × Use: Refunds arrive the same day"),
                        tuple("10:3", "Sticky note: Kiosk staff refill cups\nSticky note: without a queue"));
    }

    @Test
    void shouldStoreAnApollonVersionAndReadItsIndexedElementsBack() {
        var content = document("apollon-v1.json");
        var submitted = submitApollon(MODEL, "apollon-model/1", content);

        assertThat(submitted.created()).isTrue();
        assertThat(submissions.items(sender(student)))
                .containsExactly(new TeamSubmissions.Item(
                        submitted.itemId(),
                        MODEL,
                        "Synthetic shop",
                        submitted.versionId(),
                        1,
                        submitted.submittedAt()));
        var ref = new SubmittedVersions.Ref(submitted.itemId(), submitted.versionId());
        assertThat(versions.states(id(course), List.of(ref)))
                .containsExactlyEntriesOf(Map.of(ref, SubmittedVersions.State.AVAILABLE));
        assertThat(itemIndex.findSource(id(course), MODEL.value(), submitted.itemId()))
                .isPresent();
        var snapshot = row("SELECT * FROM team_snapshot WHERE version_id = ?", submitted.versionId());
        assertThat(snapshot)
                .containsEntry("snapshot_key", "main")
                .containsEntry("entry_route", "EDITOR_CAPTURE")
                .containsEntry("normalizer_id", "apollon-model")
                .containsEntry("normalizer_version", 1)
                .containsEntry("normalized_by", "CLIENT");
        assertThat((byte[]) snapshot.get("content")).isEqualTo(content);
        var elements = jdbc.queryForList(
                "SELECT element_id, kind, label, parent_element_id, text, first_line, last_line FROM"
                        + " team_element WHERE workspace_id = ? AND snapshot_id = ? ORDER BY first_line",
                id(course),
                snapshot.get("id"));
        assertThat(elements).hasSize(12);
        assertThat(elements.getFirst())
                .containsEntry("element_id", "c-order")
                .containsEntry("kind", "uml.class")
                .containsEntry("text", "Class \"Order\"")
                .containsEntry("first_line", 1)
                .containsEntry("last_line", 1);
        assertThat(elements.get(1))
                .containsEntry("element_id", "a-order-total")
                .containsEntry("parent_element_id", "c-order");
        assertThat(elements.get(9))
                .containsEntry("element_id", "e-lines")
                .containsEntry("first_line", 10)
                .containsEntry("last_line", 12);
    }

    @Test
    void shouldRefuseBothWrongApollonKindAndNormalizerPairsBeforeStoringAnything() {
        var content = document("apollon-v1.json");

        assertRefused(() -> submitApollon(BOARD, "apollon-model/1", content), Reason.UNSUPPORTED_KIND);
        assertRefused(() -> submitApollon(MODEL, "figma-selection/1", content), Reason.UNSUPPORTED_KIND);

        assertThat(count("SELECT count(*) FROM team_item WHERE workspace_id = ?", id(course)))
                .isZero();
        assertThat(count("SELECT count(*) FROM team_item_version WHERE workspace_id = ?", id(course)))
                .isZero();
    }

    @Test
    void shouldRefuseAModelThatCarriesItsDiagramIdAndStoreNothing() {
        var content = new String(document("apollon-v1.json"), StandardCharsets.UTF_8)
                .replaceFirst("\\{", "{\"id\":\"demo-diagram\",")
                .getBytes(StandardCharsets.UTF_8);

        assertRefused(() -> submitApollon(MODEL, "apollon-model/1", content), Reason.DOCUMENT_REFUSED);

        assertThat(count("SELECT count(*) FROM team_item WHERE workspace_id = ?", id(course)))
                .isZero();
        assertThat(count("SELECT count(*) FROM team_item_version WHERE workspace_id = ?", id(course)))
                .isZero();
    }

    @Test
    void shouldKeepAStoredTeamModelOutOfPracticeSetupBatchSchedulingAndItemSources() {
        var submitted = submitApollon(MODEL, "apollon-model/1", document("apollon-v1.json"));
        var item = itemIndex
                .findSource(id(course), MODEL.value(), submitted.itemId())
                .orElseThrow();

        assertThatThrownBy(() -> practiceItems.require(MODEL)).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> reviewBatches.requireKind(MODEL.value())).isInstanceOf(InvalidInputException.class);
        assertThat(itemSources.findSource(item)).isEmpty();
    }

    @Test
    void shouldShowInThePreviewAllThatASubmissionStoresAndStoreNothing() {
        var draft = new Draft(
                null,
                BOARD,
                "figma-selection/1",
                document("figma-v1.json"),
                " Cup return ",
                new Note("  ", true),
                URI.create("https://www.figma.com/board/abc"),
                null);

        var preview = submissions.preview(sender(student), draft);

        assertThat(count("SELECT count(*) FROM team_item")).isZero();
        assertThat(count("SELECT count(*) FROM item")).isZero();
        var submitted = submissions.submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, UUID.randomUUID());
        assertThat(preview.title()).isEqualTo("Cup return").isEqualTo(title(submitted.versionId()));
        assertThat(preview.note()).isNull();
        assertThat(count("SELECT count(*) FROM team_context")).isZero();
        assertThat(preview.liveLink()).hasToString("https://www.figma.com/board/abc");
        assertThat(jdbc.queryForList(
                        "SELECT e.element_id || '|' || e.label || '|' || e.text FROM team_element e"
                                + " WHERE e.workspace_id = ? ORDER BY e.first_line",
                        String.class,
                        id(course)))
                .containsExactlyElementsOf(preview.elements().stream()
                        .map(e -> e.id() + "|" + e.label() + "|" + String.join("\n", e.text()))
                        .toList());
        assertThat(preview.limitations()).hasSize(2);
    }

    /** Off, suspended, not a member and a foreign team read the same, so a guessed id tells nothing. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "team mentor off",
                "suspended workspace",
                "member outside the team",
                "owner outside the team",
                "member of another team",
                "left the workspace",
                "removed from the team",
                "removed team",
                "unknown team",
                "team of another workspace",
                "blocked account",
                "erased identity",
            })
    void shouldRefuseEveryCallAndStoreNothingWhenTheSenderMayNotSubmitToTheTeam(String refusal) {
        var first = submit(student, null, "figma-v1.json");
        long sending = student;
        UUID receiving = team;
        switch (refusal) {
            case "team mentor off" ->
                jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", id(course));
            case "suspended workspace" ->
                jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", id(course));
            case "member outside the team" -> sending = member(course);
            case "owner outside the team" -> sending = member(course, WorkspaceRole.OWNER);
            case "member of another team" -> {
                sending = member(course);
                team(course, sending);
            }
            case "left the workspace" -> memberships.leave(id(course), student);
            case "removed from the team" ->
                jdbc.update(
                        "DELETE FROM project_team_member WHERE workspace_id = ? AND account_id = ?",
                        id(course),
                        student);
            case "removed team" ->
                jdbc.update(
                        "UPDATE project_team SET removed_at = now() WHERE workspace_id = ? AND id = ?",
                        id(course),
                        team);
            case "unknown team" -> receiving = UUID.randomUUID();
            case "team of another workspace" -> {
                memberships.createMembership(otherCourse, student, WorkspaceRole.MEMBER);
                receiving = team(otherCourse, student);
            }
            case "blocked account" -> jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);
            case "erased identity" -> eraseIdentity(student);
            default -> throw new IllegalArgumentException(refusal);
        }
        var sender = new Sender(id(course), receiving, sending);
        var draft = draft(null, "figma-v2.json");
        long stored = count("SELECT count(*) FROM team_item_version");

        // An erased identity may still read what its team holds; it may add nothing.
        if (!refusal.equals("erased identity")) {
            assertRefused(() -> submissions.items(sender), Reason.UNAVAILABLE);
            assertRefused(() -> submissions.preview(sender, draft), Reason.UNAVAILABLE);
        }
        assertRefused(
                () -> submissions.submit(sender, CaptureRoute.PLUGIN_CAPTURE, draft, UUID.randomUUID()),
                Reason.UNAVAILABLE);
        // A retry of the stored submission is refused too: it is a new use of the team's work.
        assertRefused(
                () -> submissions.submit(
                        sender, CaptureRoute.PLUGIN_CAPTURE, draft(first.itemId(), "figma-v2.json"), UUID.randomUUID()),
                Reason.UNAVAILABLE);
        assertThat(count("SELECT count(*) FROM team_item_version")).isEqualTo(stored);
    }

    @Test
    void shouldRefuseAnItemThatIsNotAStandingItemOfTheSendersTeam() {
        UUID ownOtherTeam = team(course, student);
        long ofOtherTeam = submit(new Sender(id(course), ownOtherTeam, student), null, "figma-v1.json")
                .itemId();
        memberships.createMembership(otherCourse, student, WorkspaceRole.MEMBER);
        UUID abroadTeam = team(otherCourse, student);
        long abroad = submit(new Sender(id(otherCourse), abroadTeam, student), null, "figma-v1.json")
                .itemId();
        long removed = submit(student, null, "figma-v1.json").itemId();
        jdbc.update("UPDATE team_item SET removed_at = now() WHERE workspace_id = ? AND id = ?", id(course), removed);
        long stored = count("SELECT count(*) FROM team_item_version");

        for (long item : new long[] {ofOtherTeam, abroad, removed, Long.MAX_VALUE}) {
            var draft = draft(item, "figma-v2.json");
            assertRefused(() -> submissions.preview(sender(student), draft), Reason.ITEM_UNAVAILABLE);
            assertRefused(
                    () -> submissions.submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, UUID.randomUUID()),
                    Reason.ITEM_UNAVAILABLE);
        }
        assertThat(count("SELECT count(*) FROM team_item_version")).isEqualTo(stored);
    }

    @Test
    void shouldRefuseAnItemOfAnotherKind() {
        long model = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.model', now()) RETURNING id",
                Long.class,
                id(course),
                team));
        var draft = draft(model, "figma-v1.json");

        assertRefused(() -> submissions.preview(sender(student), draft), Reason.UNSUPPORTED_KIND);
        assertRefused(
                () -> submissions.submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, UUID.randomUUID()),
                Reason.UNSUPPORTED_KIND);
        assertThat(count("SELECT count(*) FROM team_item_version")).isZero();
    }

    @Test
    void shouldStoreNothingAndNameOnlyTheCodeWhenTheIndexerRefusesTheDocument() {
        var named = new String(document("figma-v1.json"), StandardCharsets.UTF_8)
                .replace("\"text\": \"Deposit machine\"", "\"text\": \"Deposit machine\", \"authorName\": \"Ada\"");
        var draft = new Draft(
                null, BOARD, "figma-selection/1", named.getBytes(StandardCharsets.UTF_8), null, null, null, null);

        assertThatThrownBy(() ->
                        submissions.submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, UUID.randomUUID()))
                .isInstanceOfSatisfying(TeamSubmissionRefusedException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(Reason.DOCUMENT_REFUSED);
                    assertThat(refused.refusal()).isEqualTo(SnapshotRefusal.UNKNOWN_FIELD);
                    assertThat(refused.getBody().toString())
                            .contains("UNKNOWN_FIELD")
                            .doesNotContain("Ada", "authorName", "Deposit");
                });
        assertThat(count("SELECT count(*) FROM team_item")).isZero();
        assertThat(count("SELECT count(*) FROM item")).isZero();
    }

    @Test
    void shouldReturnTheVersionThatTheRequestKeyMadeWhenTheSameDraftComesAgain() {
        var key = UUID.randomUUID();
        var draft = new Draft(
                null,
                BOARD,
                "figma-selection/1",
                document("figma-v1.json"),
                "Cup return",
                new Note("Why", false),
                URI.create("https://www.figma.com/board/abc"),
                null);
        var first = submissions.submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, key);

        var retried = submissions.submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, key);
        // A caller that learned the item from the first answer names it.
        var named = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        first.itemId(),
                        BOARD,
                        draft.normalizer(),
                        draft.document(),
                        draft.title(),
                        draft.note(),
                        draft.liveLink(),
                        null),
                key);

        for (var again : List.of(retried, named)) {
            assertThat(again.created()).isFalse();
            assertThat(again.versionId()).isEqualTo(first.versionId());
            assertThat(again.itemId()).isEqualTo(first.itemId());
            assertThat(again.expiresAt()).isEqualTo(first.expiresAt());
        }
        assertThat(count("SELECT count(*) FROM team_item")).isOne();
        assertThat(count("SELECT count(*) FROM team_item_version")).isOne();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"document", "title", "note", "shared", "link", "extent", "no extent", "item", "member", "ended"})
    void shouldRefuseARequestKeyThatAlreadyStandsForOtherWork(String change) {
        var key = UUID.randomUUID();
        var note = new Note("Why", false);
        var link = URI.create("https://www.figma.com/board/abc");
        var first = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        null,
                        BOARD,
                        "figma-selection/1",
                        document("figma-v1.json"),
                        "Cup return",
                        note,
                        link,
                        null,
                        CapturedExtent.WHOLE_PAGE),
                key);
        long other = submit(student, null, "figma-v2.json").itemId();
        if (change.equals("ended")) {
            jdbc.update(
                    "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE workspace_id = ? AND id = ?",
                    id(course),
                    first.versionId());
        }
        var draft = new Draft(
                change.equals("item") ? other : null,
                BOARD,
                "figma-selection/1",
                document(change.equals("document") ? "figma-v2.json" : "figma-v1.json"),
                change.equals("title") ? "Cups" : "Cup return",
                change.equals("note") ? null : change.equals("shared") ? new Note("Why", true) : note,
                change.equals("link") ? null : link,
                null,
                change.equals("no extent")
                        ? null
                        : change.equals("extent") ? CapturedExtent.PART_OF_PAGE : CapturedExtent.WHOLE_PAGE);
        var sender = sender(change.equals("member") ? classmate : student);
        long stored = count("SELECT count(*) FROM team_item_version");

        assertRefused(
                () -> submissions.submit(sender, CaptureRoute.PLUGIN_CAPTURE, draft, key), Reason.REQUEST_KEY_REUSED);
        assertThat(count("SELECT count(*) FROM team_item_version")).isEqualTo(stored);
    }

    @Test
    void shouldKeepOneVersionWhenTheSameRequestArrivesTwiceAtOnce() throws Exception {
        var key = UUID.randomUUID();
        var draft = draft(null, "figma-v1.json");
        var holding = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.query(
                        "SELECT pg_advisory_xact_lock(hashtextextended('team_submission:' || ? || ':' || ?, 0))",
                        rs -> {},
                        Long.toString(id(course)),
                        team.toString()));

        var one = CompletableFuture.supplyAsync(
                () -> submissions.submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, key));
        var two = CompletableFuture.supplyAsync(
                () -> submissions.submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, key));
        holding.commitAfter(one, () -> awaitWaiting(2));

        assertThat(List.of(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS)))
                .extracting(Submitted::created)
                .containsExactlyInAnyOrder(true, false);
        assertThat(one.get().versionId()).isEqualTo(two.get().versionId());
        assertThat(count("SELECT count(*) FROM team_item")).isOne();
        assertThat(count("SELECT count(*) FROM team_item_version")).isOne();
    }

    @Test
    void shouldGiveTwoSubmissionsToOneItemAtOnceTheirOwnSequenceNumbers() throws Exception {
        long item = submit(student, null, "figma-v1.json").itemId();
        var holding = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.query(
                        "SELECT id FROM team_item WHERE workspace_id = ? AND id = ? FOR NO KEY UPDATE",
                        rs -> {},
                        id(course),
                        item));

        var renamed = new String(document("figma-v1.json"), StandardCharsets.UTF_8)
                .replace("Deposit machine", "Deposit kiosk")
                .getBytes(StandardCharsets.UTF_8);

        var one = CompletableFuture.supplyAsync(() -> submit(student, item, "figma-v2.json"));
        var two = CompletableFuture.supplyAsync(() -> submissions.submit(
                sender(classmate),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(item, BOARD, "figma-selection/1", renamed, null, null, null, null),
                UUID.randomUUID()));
        holding.commitAfter(one, () -> awaitWaiting(2));

        assertThat(List.of(
                        one.get(20, TimeUnit.SECONDS).sequence(),
                        two.get(20, TimeUnit.SECONDS).sequence()))
                .containsExactlyInAnyOrder(2, 3);
    }

    @Test
    void shouldReturnTheNewestVersionWhenItAlreadyHoldsTheDocument() {
        var first = submit(student, null, "figma-v1.json");

        var again = submissions.submit(
                sender(classmate),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        first.itemId(),
                        BOARD,
                        "figma-selection/1",
                        document("figma-v1.json"),
                        "Another title",
                        new Note("Another note", true),
                        null,
                        null),
                UUID.randomUUID());

        assertThat(again.created()).isFalse();
        assertThat(again.versionId()).isEqualTo(first.versionId());
        assertThat(title(first.versionId())).isEqualTo("Cup return");
        assertThat(count("SELECT count(*) FROM team_item_version")).isOne();
        assertThat(count("SELECT count(*) FROM team_context")).isZero();
    }

    /** The same document can become a part of the page: a member adds a note beside it. The first version stays. */
    @Test
    void shouldStoreANewVersionWhenTheSameDocumentComesWithAnotherExtent() {
        var notSaid = submit(student, null, "figma-v1.json");
        var whole = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                draft(notSaid.itemId(), CapturedExtent.WHOLE_PAGE),
                UUID.randomUUID());
        var part = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                draft(notSaid.itemId(), CapturedExtent.PART_OF_PAGE),
                UUID.randomUUID());

        assertThat(List.of(whole.sequence(), part.sequence())).containsExactly(2, 3);
        assertThat(jdbc.queryForList(
                        "SELECT coalesce(extent, '-') FROM team_item_version WHERE workspace_id = ? ORDER BY sequence_number",
                        String.class,
                        id(course)))
                .containsExactly("-", "WHOLE_PAGE", "PART_OF_PAGE");
    }

    /** A sender that does not say the extent cannot vouch for the whole page that an earlier version holds. */
    @Test
    void shouldStoreOneNewVersionOfUnknownExtentWhenTheSameDocumentComesWithoutOne() {
        var whole = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                draft(null, CapturedExtent.WHOLE_PAGE),
                UUID.randomUUID());
        var wholeAgain = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                draft(whole.itemId(), CapturedExtent.WHOLE_PAGE),
                UUID.randomUUID());
        var notSaid = submit(student, whole.itemId(), "figma-v1.json");
        var notSaidAgain = submit(student, whole.itemId(), "figma-v1.json");

        assertThat(wholeAgain.versionId()).isEqualTo(whole.versionId());
        assertThat(notSaid.created()).isTrue();
        assertThat(notSaidAgain.created()).isFalse();
        assertThat(notSaidAgain.versionId()).isEqualTo(notSaid.versionId());
        assertThat(jdbc.queryForList(
                        "SELECT coalesce(extent, '-') FROM team_item_version WHERE item_id = ? ORDER BY sequence_number",
                        String.class,
                        whole.itemId()))
                .containsExactly("WHOLE_PAGE", "-");
    }

    @Test
    void shouldReturnTheNewestVersionWithItsOwnSourceKeyWhenTheSameDocumentComesWithAnotherKey() {
        UUID original = UUID.randomUUID();
        var first = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        null,
                        BOARD,
                        "figma-selection/1",
                        document("figma-v1.json"),
                        "Cup return",
                        null,
                        null,
                        original),
                UUID.randomUUID());

        var again = submissions.submit(
                sender(student),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        first.itemId(),
                        BOARD,
                        "figma-selection/1",
                        document("figma-v1.json"),
                        "Cup return",
                        null,
                        null,
                        UUID.randomUUID()),
                UUID.randomUUID());

        assertThat(first.sourceKey()).isEqualTo(original);
        assertThat(again.created()).isFalse();
        assertThat(again.versionId()).isEqualTo(first.versionId());
        assertThat(again.sourceKey()).isEqualTo(original);
        assertThat(count("SELECT count(*) FROM team_item_version WHERE item_id = ?", first.itemId()))
                .isOne();
        assertThat(count(
                        "SELECT count(*) FROM team_snapshot WHERE version_id = ? AND source_key = ?",
                        first.versionId(),
                        original))
                .isOne();
    }

    @Test
    void shouldStoreANewVersionWhenAnOlderDocumentComesBackOrTheNewestVersionHasEnded() {
        var first = submit(student, null, "figma-v1.json");
        var second = submit(student, first.itemId(), "figma-v2.json");

        var reverted = submit(student, first.itemId(), "figma-v1.json");
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE workspace_id = ? AND id = ?",
                id(course),
                reverted.versionId());
        var resubmitted = submit(student, first.itemId(), "figma-v1.json");

        assertThat(List.of(second, reverted, resubmitted))
                .extracting(Submitted::sequence, Submitted::created)
                .containsExactly(tuple(2, true), tuple(3, true), tuple(4, true));
        // An earlier version stays as it was submitted.
        assertThat(count(
                        "SELECT count(*) FROM team_snapshot WHERE version_id IN (?, ?)",
                        first.versionId(),
                        second.versionId()))
                .isEqualTo(2);
    }

    @Test
    void shouldStoreANewVersionWhenTheNewestVersionIsPastItsExpiryDate() {
        var first = submit(student, null, "figma-v1.json");
        jdbc.update(
                "UPDATE team_item_version SET expires_at = ? WHERE workspace_id = ? AND id = ?",
                OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1),
                id(course),
                first.versionId());

        assertThat(submit(student, first.itemId(), "figma-v1.json").sequence()).isEqualTo(2);
    }

    @Test
    void shouldListEachStandingItemWithItsNewestReadableVersion() {
        var older = submit(student, null, "figma-v1.json");
        var newer = submit(student, null, "figma-v1.json");
        var olderSecond = submit(classmate, older.itemId(), "figma-v2.json");
        var ended = submit(student, null, "figma-v1.json");
        var removed = submit(student, null, "figma-v1.json");
        var fallsBack = submit(student, null, "figma-v1.json");
        var fallsBackSecond = submit(student, fallsBack.itemId(), "figma-v2.json");
        for (UUID version : List.of(ended.versionId(), fallsBackSecond.versionId())) {
            jdbc.update(
                    "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE workspace_id = ? AND id = ?",
                    id(course),
                    version);
        }
        jdbc.update(
                "UPDATE team_item SET removed_at = now() WHERE workspace_id = ? AND id = ?",
                id(course),
                removed.itemId());
        submit(new Sender(id(course), team(course, student), student), null, "figma-v1.json");

        var items = submissions.items(sender(classmate));

        assertThat(items)
                .extracting(
                        TeamSubmissions.Item::itemId,
                        TeamSubmissions.Item::newestVersionId,
                        TeamSubmissions.Item::newestSequence)
                .containsExactly(
                        tuple(fallsBack.itemId(), fallsBack.versionId(), 1),
                        tuple(older.itemId(), olderSecond.versionId(), 2),
                        tuple(newer.itemId(), newer.versionId(), 1));
        assertThat(items).allSatisfy(item -> {
            assertThat(item.kind()).isEqualTo(BOARD);
            assertThat(item.title()).isEqualTo("Cup return");
        });
    }

    @Test
    void shouldLeaveRestrictedItemsOutOfTheSubmissionList() {
        var restricted = submit(student, null, "figma-v1.json");
        var readable = submit(classmate, null, "figma-v1.json");
        assertThat(submissions.items(sender(classmate)))
                .extracting(TeamSubmissions.Item::itemId)
                .contains(restricted.itemId(), readable.itemId());

        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", student);

        var listed = submissions.items(sender(classmate));
        assertThat(listed)
                .extracting(TeamSubmissions.Item::itemId, TeamSubmissions.Item::title)
                .contains(tuple(readable.itemId(), "Cup return"));
        assertThat(listed).extracting(TeamSubmissions.Item::itemId).doesNotContain(restricted.itemId());
    }

    @Test
    void shouldOmitASelectedVersionWithdrawnBeforeItsSubmittersRestrictionLifts() {
        var selected = submit(student, null, "figma-v1.json");
        var readable = submit(classmate, null, "figma-v1.json");
        UUID restriction = eraseIdentity(student);
        var write = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // Let the real list query capture the old title, then commit both changes before attribution reads.
        MethodInterceptor afterList = call -> {
            var result = call.proceed();
            if (call.getMethod().getName().equals("findItems")) {
                write.executeWithoutResult(status -> assertThat(jdbc.update(
                                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL"
                                        + " WHERE workspace_id = ? AND id = ?",
                                id(course),
                                selected.versionId()))
                        .isOne());
                write.executeWithoutResult(
                        status -> assertThat(jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction))
                                .isOne());
            }
            return result;
        };
        var repositoryProxy = (Advised) submissionRows;
        repositoryProxy.addAdvice(0, afterList);
        try {
            var listed = submissions.items(sender(classmate));
            assertThat(listed)
                    .extracting(TeamSubmissions.Item::itemId, TeamSubmissions.Item::title)
                    .contains(tuple(readable.itemId(), "Cup return"));
            assertThat(listed).extracting(TeamSubmissions.Item::newestVersionId).doesNotContain(selected.versionId());
        } finally {
            repositoryProxy.removeAdvice(afterList);
        }
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM team_item_version WHERE workspace_id = ? AND id = ?",
                        String.class,
                        id(course),
                        selected.versionId()))
                .isEqualTo("WITHDRAWN");
    }

    @Test
    void shouldRemoveTheRecordThatReviewsNameWhenItsItemOrTeamIsRemoved() {
        var removedItem = submit(student, null, "figma-v1.json");
        UUID otherTeam = team(course, student);
        var removedWithTeam = submit(new Sender(id(course), otherTeam, student), null, "figma-v1.json");
        var kept = submit(student, null, "figma-v1.json");

        jdbc.update(
                "UPDATE team_item SET removed_at = now() WHERE workspace_id = ? AND id = ?",
                id(course),
                removedItem.itemId());
        jdbc.update(
                "UPDATE project_team SET removed_at = now() WHERE workspace_id = ? AND id = ?", id(course), otherTeam);

        for (long removed : new long[] {removedItem.itemId(), removedWithTeam.itemId()}) {
            assertThat(recordRemoved(removed)).isTrue();
        }
        assertThat(recordRemoved(kept.itemId())).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"leave", "team removal"})
    void shouldRefuseASubmissionWhoseMembershipOrTeamEndsWhileItRuns(String end) throws Exception {
        var ending = HeldTransaction.holdIn(transactions, jdbc, () -> end(end));

        var submitting = CompletableFuture.supplyAsync(() -> submit(student, null, "figma-v1.json"));
        ending.commitAfter(submitting);

        assertThatThrownBy(submitting::join)
                .isInstanceOf(CompletionException.class)
                .cause()
                .isInstanceOfSatisfying(
                        TeamSubmissionRefusedException.class,
                        refused -> assertThat(refused.reason()).isEqualTo(Reason.UNAVAILABLE));
        assertThat(count("SELECT count(*) FROM team_item")).isZero();
    }

    @Test
    void shouldEndWhatASubmissionStoredWhenTheTeamIsRemovedAfterIt() throws Exception {
        var stored = new UUID[1];
        var submitting = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> stored[0] = submit(student, null, "figma-v1.json").versionId());

        var ending = CompletableFuture.runAsync(() -> end("team removal"));
        submitting.commitAfter(ending);
        ending.get(20, TimeUnit.SECONDS);

        assertThat(state(stored[0])).isEqualTo("WITHDRAWN");
        assertThat(count("SELECT count(*) FROM team_snapshot")).isZero();
    }

    /** What a leave does to the versions is the team's retention rule, not the writer's; here it only must not hang. */
    @Test
    void shouldLetALeaveFinishWhileASubmissionHoldsItsLocks() throws Exception {
        var submitting = HeldTransaction.holdIn(transactions, jdbc, () -> submit(student, null, "figma-v1.json"));

        var ending = CompletableFuture.runAsync(() -> end("leave"));
        submitting.commitAfter(ending);
        ending.get(20, TimeUnit.SECONDS);

        assertThat(count(
                        "SELECT count(*) FROM project_team_member WHERE workspace_id = ? AND account_id = ?",
                        id(course),
                        student))
                .isZero();
    }

    @Test
    void shouldRefuseASubmissionThatWaitedAtTheWorkspaceForItsAuthorsLeave() throws Exception {
        long workspaceId = id(course);
        var leaving = HeldTransaction.holdIn(transactions, jdbc, () -> memberships.leave(workspaceId, student));
        var requestKey = UUID.randomUUID();

        var submitting = CompletableFuture.supplyAsync(() -> submissions.submit(
                sender(student), CaptureRoute.PLUGIN_CAPTURE, draft(null, "figma-v1.json"), requestKey));
        leaving.commitAfter(
                submitting,
                () -> assertThat(leaving.blockedStatements())
                        .anySatisfy(statement -> assertThat(statement)
                                .containsIgnoringCase("from workspace")
                                .containsIgnoringCase("for share")));

        assertThatThrownBy(() -> submitting.get(20, TimeUnit.SECONDS))
                .cause()
                .isInstanceOfSatisfying(
                        TeamSubmissionRefusedException.class,
                        refused -> assertThat(refused.reason()).isEqualTo(Reason.UNAVAILABLE));
        assertThat(jdbc.queryForList(
                        "SELECT id FROM team_item_version WHERE workspace_id = ? AND request_key = ?",
                        UUID.class,
                        workspaceId,
                        requestKey))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT left_at IS NOT NULL FROM membership WHERE workspace_id = ? AND account_id = ?",
                        Boolean.class,
                        workspaceId,
                        student))
                .isTrue();
    }

    /** The work stays with the team; the erasure takes the person's name and note from it. */
    @Test
    void shouldKeepTheWorkAndTakeThePersonFromItWhenItsAccountIsErasedBesideASubmission() throws Exception {
        var stored = new UUID[1];
        var draft = new Draft(
                null,
                BOARD,
                "figma-selection/1",
                document("figma-v1.json"),
                "Cup return",
                new Note("We added the refund step.", true),
                null,
                null);
        var submitting = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> stored[0] = submissions
                        .submit(sender(student), CaptureRoute.PLUGIN_CAPTURE, draft, UUID.randomUUID())
                        .versionId());

        var erasure = CompletableFuture.runAsync(() -> personData.eraseForAccount(student));
        submitting.commitAfter(erasure);
        erasure.get(60, TimeUnit.SECONDS);

        assertThat(state(stored[0])).isEqualTo("AVAILABLE");
        assertThat(count("SELECT count(*) FROM team_item_version WHERE id = ? AND submitted_by IS NULL", stored[0]))
                .isOne();
        assertThat(count("SELECT count(*) FROM team_snapshot WHERE version_id = ?", stored[0]))
                .isOne();
        assertThat(count("SELECT count(*) FROM team_context WHERE version_id = ?", stored[0]))
                .isZero();
        assertRefused(() -> submit(student, null, "figma-v2.json"), Reason.UNAVAILABLE);
    }

    /** The item is held past the pool's lock bound, as by a change that does not finish. */
    @Test
    void shouldAnswerBusyAndStoreNothingWhenAnotherWriterHoldsTheItemTooLong() throws Exception {
        long item = submit(student, null, "figma-v1.json").itemId();
        var holding = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.query(
                        "SELECT id FROM team_item WHERE workspace_id = ? AND id = ? FOR UPDATE",
                        rs -> {},
                        id(course),
                        item));

        var submitting = CompletableFuture.supplyAsync(() -> submit(student, item, "figma-v2.json"));

        try {
            assertThatThrownBy(() -> submitting.get(18, TimeUnit.SECONDS))
                    .cause()
                    .isInstanceOfSatisfying(
                            TeamSubmissionRefusedException.class,
                            refused -> assertThat(refused.reason()).isEqualTo(Reason.BUSY));
        } finally {
            holding.commitAfter(submitting);
        }
        assertThat(count("SELECT count(*) FROM team_item_version")).isOne();
    }

    /**
     * R2: a default project end ends a new version at its keep-until, or 365 days after submission if that is earlier.
     */
    @Test
    void shouldEndANewVersionAtTheKeepUntilOfTheDefaultProjectEndOrAfter365DaysIfEarlier() {
        LocalDate soon = LocalDate.now(ZoneOffset.UTC).plusDays(10);
        retention.set(id(course), soon, true);

        var bounded = submit(student, null, "figma-v1.json");

        assertThat(bounded.expiresAt()).isEqualTo(TeamWorkRetentionService.keepUntil(soon, Period.ofMonths(6)));
        LocalDate late = LocalDate.now(ZoneOffset.UTC).plusYears(2);
        retention.set(id(course), late, true);
        var ceiling = submit(student, null, "figma-v2.json");
        assertThat(Duration.between(ceiling.submittedAt(), ceiling.expiresAt())).isEqualTo(Duration.ofDays(365));
    }

    /** R8: once the keep-until has passed, the workspace keeps no new work and nothing is stored. */
    @Test
    void shouldRefuseASubmissionAndStoreNothingWhenTheKeepUntilHasPassed() {
        retention.set(id(course), LocalDate.now(ZoneOffset.UTC).minusYears(2), true);

        assertRefused(() -> submit(student, null, "figma-v1.json"), Reason.RETENTION_ENDED);

        assertThat(count("SELECT count(*) FROM team_item_version WHERE workspace_id = ?", id(course)))
                .isZero();
        assertThat(count("SELECT count(*) FROM team_item WHERE workspace_id = ?", id(course)))
                .isZero();
    }

    /** R11: a submit waits for a change of the default project end, and then reads the new keep-until. */
    @Test
    void shouldWaitForAChangeOfTheDefaultProjectEndAndThenEndTheVersionAtItsKeepUntil() throws Exception {
        LocalDate soon = LocalDate.now(ZoneOffset.UTC).plusDays(3);
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> retention.set(id(course), soon, true));

        var submitting = CompletableFuture.supplyAsync(() -> submit(student, null, "figma-v1.json"));
        holding.commitAfter(submitting);

        assertThat(submitting.get(20, TimeUnit.SECONDS).expiresAt())
                .isEqualTo(TeamWorkRetentionService.keepUntil(soon, Period.ofMonths(6)));
    }

    /** The port the review side reads an ended version through, so a stored version is one it knows. */
    @Test
    void shouldStoreAVersionThatTheReviewSideReadsAsAvailable() {
        var submitted = submit(student, null, "figma-v1.json");
        var ref = new SubmittedVersions.Ref(submitted.itemId(), submitted.versionId());

        assertThat(versions.states(id(course), List.of(ref))).containsEntry(ref, SubmittedVersions.State.AVAILABLE);
    }

    private void end(String end) {
        if (end.equals("leave")) {
            jdbc.update(
                    "DELETE FROM project_team_member WHERE workspace_id = ? AND team_id = ? AND account_id = ?",
                    id(course),
                    team,
                    student);
        } else {
            jdbc.update(
                    "UPDATE project_team SET removed_at = now() WHERE workspace_id = ? AND id = ?", id(course), team);
        }
    }

    private void awaitWaiting(int sessions) {
        Awaitility.await().atMost(Duration.ofSeconds(8)).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return Objects.requireNonNull(jdbc.queryForObject(
                            "SELECT count(*) FROM pg_stat_activity WHERE cardinality(pg_blocking_pids(pid)) > 0",
                            Integer.class))
                    >= sessions;
        });
    }

    private Sender sender(long account) {
        return new Sender(id(course), team, account);
    }

    private static Draft draft(@Nullable Long item, String fixture) {
        return new Draft(item, BOARD, "figma-selection/1", document(fixture), "Cup return", null, null, null);
    }

    private static Draft draft(@Nullable Long item, CapturedExtent extent) {
        return new Draft(
                item, BOARD, "figma-selection/1", document("figma-v1.json"), "Cup return", null, null, null, extent);
    }

    private Submitted submit(long account, @Nullable Long item, String fixture) {
        return submit(sender(account), item, fixture);
    }

    private Submitted submit(Sender sender, @Nullable Long item, String fixture) {
        return submissions.submit(sender, CaptureRoute.PLUGIN_CAPTURE, draft(item, fixture), UUID.randomUUID());
    }

    private Submitted submitApollon(ItemKind kind, String normalizer, byte[] content) {
        return submissions.submit(
                sender(student),
                CaptureRoute.EDITOR_CAPTURE,
                new Draft(null, kind, normalizer, content, "Synthetic shop", null, null, null),
                UUID.randomUUID());
    }

    private static byte[] document(String fixture) {
        try {
            return new ClassPathResource("team-review/" + fixture).getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertRefused(Runnable call, Reason reason) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        TeamSubmissionRefusedException.class,
                        refused -> assertThat(refused.reason()).isEqualTo(reason));
    }

    private Workspace workspace(String name) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace.getId());
        return workspace;
    }

    private long member(Workspace workspace) {
        return member(workspace, WorkspaceRole.MEMBER);
    }

    private long member(Workspace workspace, WorkspaceRole role) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(workspace, account, role);
        return account;
    }

    /** A permanent control on the account's linked identity, as an erasure of that person leaves it. */
    private UUID eraseIdentity(long account) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("S" + UUID.randomUUID().toString().substring(0, 8));
        identity.setProviderTeamId("");
        identities.save(identity);
        return databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), identity.getProviderUserKey(), "");
    }

    private UUID team(Workspace workspace, long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(workspace));
        for (long account : accountIds) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    id(workspace),
                    id,
                    account);
        }
        return id;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private Map<String, @Nullable Object> row(String sql, Object argument) {
        return jdbc.queryForMap(sql, argument);
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }

    private @Nullable String title(UUID version) {
        return jdbc.queryForObject("SELECT title FROM team_item_version WHERE id = ?", String.class, version);
    }

    private String state(UUID version) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM team_item_version WHERE id = ?", String.class, version));
    }

    private boolean recordRemoved(long teamItem) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT removed_at IS NOT NULL FROM item WHERE workspace_id = ? AND source_id = ?"
                        + " AND kind = 'team.board'",
                Boolean.class,
                id(course),
                teamItem));
    }
}
