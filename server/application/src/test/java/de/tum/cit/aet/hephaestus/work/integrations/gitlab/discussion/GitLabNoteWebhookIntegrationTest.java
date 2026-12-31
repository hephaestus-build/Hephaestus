package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RefusedPublication;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** GitLab's events about notes, from the recorded payload to GitLab's own tables and the reviews they start. */
class GitLabNoteWebhookIntegrationTest extends GitLabTablesIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-31T18:03:56Z");
    /** The last commit of the merge request in the recorded event. */
    private static final String HOOK_HEAD = "11499a581bf88090fa5e0abbf6d73e10e6fb56a7";

    private static final String REVIEWED = "c".repeat(40);

    /** The three places where a note can stand. */
    private enum On {
        ISSUE,
        MERGE_REQUEST,
        CHANGES
    }

    @Autowired
    private GitLabNoteEventHandler handler;

    @Autowired
    private GitLabDiscussionWriter writer;

    @Autowired
    private GitLabDeletedItems deletedItems;

    @Autowired
    private List<ProviderEventProof> proofs;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private GitLabProjectAdmission admission;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private ObjectMapper mapper;

    private final long noteId = nativeId();
    private final String discussionId = UUID.randomUUID().toString().replace("-", "") + "00000000";
    private GitLabIssue issue;
    private MergeRequest change;

    @BeforeEach
    void openTheWork() {
        issue = issue(5, 0);
        change = mergeRequest(2, true);
        setHead(HOOK_HEAD);
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreANoteAndItsEditUnderItsAuthor(On on) {
        receive(payload(on));

        assertThat(stored())
                .containsEntry("author_id", reviewer.getId())
                .containsEntry("merge_request_id", on == On.ISSUE ? null : change.getId())
                .containsEntry("issue_id", on == On.ISSUE ? issue.getId() : null)
                .containsEntry("new_path", on == On.CHANGES ? "src/auth.ts" : null);
        assertThat((String) stored().get("body")).isNotBlank();

        receive(edited(payload(on), "Other words", author));
        receive(edited(payload(on), "Other words", author));

        assertThat(stored()).containsEntry("author_id", reviewer.getId()).containsEntry("body", "Other words");
    }

    /** The parent that the note creates names nobody when its author is erased, and has no words of theirs (#6208). */
    @ParameterizedTest
    @EnumSource
    void shouldStoreTheUnknownParentOfANoteWithoutTheWordsOfAnErasedAuthor(On on) {
        erase(author);
        long parent = nativeId();
        var payload = payload(on);
        name(payload, on, parent, 77);

        receive(payload);

        assertThat(jdbc.queryForMap(
                        "SELECT author_id, title, description, web_url, authored_text_erased FROM " + table(on)
                                + " WHERE provider_id = ? AND native_id = ?",
                        providerId,
                        parent))
                .containsEntry("author_id", null)
                .containsEntry("title", "Erased work")
                .containsEntry("description", null)
                .containsEntry("web_url", null)
                .containsEntry("authored_text_erased", true);
        assertThat(stored()).containsEntry("author_id", reviewer.getId());
    }

    /**
     * An earlier release stored a note under its editor, with facts in two workspaces. Once its author is erased, the
     * next event leaves the row with no author and no words, and no workspace keeps a fact about it (#6206). No later
     * event brings the words back, whomever it names (#6208).
     */
    @ParameterizedTest
    @EnumSource
    void shouldWithholdTheStoredNoteOfAnErasedAuthorInEveryWorkspace(On on) {
        receive(payload(on));
        long row = (long) Objects.requireNonNull(stored().get("id"));
        jdbc.update("UPDATE gitlab.note SET author_id = ? WHERE id = ?", author.getId(), row);
        long other = Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("other-" + UUID.randomUUID()))
                .getId());
        for (long workspace : List.of(workspaceId, other)) fact(workspace, on, row);
        erase(reviewer);

        receive(edited(payload(on), "Their words", author));

        assertWithheld();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM activity_event WHERE target_type = ? AND target_id = ?",
                        Long.class,
                        target(on),
                        row))
                .isZero();

        var another = edited(payload(on), "Their words", author);
        attributes(another).put("author_id", author.getNativeId());
        receive(another);
        var nobody = edited(payload(on), "Their words", author);
        attributes(nobody).remove("author_id");
        receive(nobody);

        assertWithheld();
    }

    /**
     * The writer locks the note before it asks whether the author was erased. An erasure that holds the row makes the
     * write wait, and the write then sees it: it stores no words and reports nothing (#6206).
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSeeAnErasureThatHoldsTheNoteWhileTheWriteWaits(boolean sync) throws Exception {
        receive(payload(On.CHANGES));
        events.clear();
        var erasure = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.update("UPDATE gitlab.note SET authored_text_erased = TRUE WHERE native_id = ?", noteId);
            erase(reviewer);
        });

        var write = CompletableFuture.runAsync(() -> {
            if (sync) read(noteId);
            else receive(edited(payload(On.CHANGES), "Their words", author));
        });
        erasure.commitAfter(write, () -> assertThat(write).isNotDone());
        write.get(20, TimeUnit.SECONDS);

        assertWithheld();
        assertThat(events.inRepository(ScmDomainEvent.ReviewCommentAuthorCorrected.class, project.getId()))
                .isEmpty();
    }

    /** GitLab can deliver the event of a note after somebody deleted the note. */
    @ParameterizedTest
    @EnumSource
    void shouldNotStoreANoteAgainThatGitLabDeleted(On on) {
        delete(GitLabDeletedItem.Kind.NOTE, noteId);

        receive(payload(on));
        receive(edited(payload(on), "Late words", author));
        if (on == On.CHANGES) read(noteId);

        assertThat(rows()).isZero();
        assertThat(discussions.find(change.getId(), "gid://gitlab/Discussion/" + discussionId))
                .isEmpty();
    }

    /** A note does not bring its deleted issue or merge request back. */
    @ParameterizedTest
    @EnumSource
    void shouldNotStoreTheDeletedParentOfALateNoteAgain(On on) {
        long parent = nativeId();
        delete(on == On.ISSUE ? GitLabDeletedItem.Kind.ISSUE : GitLabDeletedItem.Kind.MERGE_REQUEST, parent);
        var payload = payload(on);
        name(payload, on, parent, 78);

        receive(payload);

        assertNoParentNorNote(on, parent);
    }

    /** The number that the event names is free, but the issue or merge request is stored at another one. */
    @ParameterizedTest
    @EnumSource
    void shouldNotStoreASecondParentWhenAnotherNumberHoldsIt(On on) {
        var payload = payload(on);
        long parent = on == On.ISSUE ? issue.getNativeId() : change.getNativeId();
        name(payload, on, parent, 79);

        receive(payload);

        assertThat(rows()).isZero();
        assertThat(jdbc.queryForList(
                        "SELECT iid FROM " + table(on) + " WHERE provider_id = ? AND native_id = ?",
                        Integer.class,
                        providerId,
                        parent))
                .containsExactly(on == On.ISSUE ? 5 : 2);
    }

    /** GitLab numbers issues and merge requests apart, and gives the ids of its two tables apart. */
    @Test
    void shouldKeepAnIssueAndAMergeRequestWithTheSameNumberAndIdApart() {
        var payload = payload(On.ISSUE);
        name(payload, On.ISSUE, change.getNativeId(), change.getIid());

        receive(payload);

        assertThat(issues.findByProviderIdAndNativeId(providerId, change.getNativeId()))
                .hasValueSatisfying(
                        stored -> assertThat(stored().get("issue_id")).isEqualTo(stored.getId()));
        assertThat(stored()).containsEntry("merge_request_id", null);
    }

    @ParameterizedTest
    @CsvSource({"ISSUE, NONE, INTERNAL", "MERGE_REQUEST, NONE, INTERNAL", "ISSUE, REFUSED, REFUSED"})
    void shouldRecordAnInternalNoteWithoutItsWordsAndWithoutClearingARefusal(
            On on, UnstoredNotes before, UnstoredNotes after) {
        if (before != UnstoredNotes.NONE)
            transactions.executeWithoutResult(status -> issues.recordUnstoredNote(issue.getId(), before));
        var payload = payload(on);
        attributes(payload).put("internal", true);

        receive(payload);

        assertThat(rows()).isZero();
        assertThat(
                        on == On.ISSUE
                                ? issues.findById(issue.getId()).orElseThrow().getDiscussionsUnstoredNotes()
                                : mergeRequests
                                        .findById(change.getId())
                                        .orElseThrow()
                                        .getDiscussionsUnstoredNotes())
                .isEqualTo(after);
    }

    // A command that asks for a review

    @Test
    void shouldAskForAReviewOfTheItemOfTheWorkspace() {
        long itemId = item(ScmItemEvents.PULL_REQUEST, change).itemId();
        var payload = command();
        ((ObjectNode) payload.get("merge_request")).put("source_project_id", 999_999L);

        receive(payload);

        assertThat(commands()).singleElement().satisfies(command -> {
            assertThat(command.itemId()).isEqualTo(itemId);
            assertThat(command.providerId()).isEqualTo(providerId);
            assertThat(command.authorNativeId()).isEqualTo(reviewer.getNativeId());
            assertThat(command.commentId()).isEqualTo(noteId);
        });
    }

    @Test
    void shouldStoreTheNoteAndItsCommandTogetherWhenTheFirstAttemptFailsAtTheCommand() {
        item(ScmItemEvents.PULL_REQUEST, change);
        try (var _ = new RefusedPublication(BotCommandReceivedEvent.class)) {
            assertThatThrownBy(() -> receive(command())).hasStackTraceContaining("refused by a test");
        }
        assertThat(rows()).isZero();

        receive(command());

        assertThat(commands()).hasSize(1);
        assertThat(rows()).isOne();
    }

    @Test
    void shouldNotAskForAReviewWhenALaterEditRemovedTheCommand() {
        item(ScmItemEvents.PULL_REQUEST, change);
        receive(edited(payload(On.MERGE_REQUEST), "Never mind", reviewer));

        receive(command());

        assertThat(commands()).isEmpty();
        assertThat(stored()).containsEntry("body", "Never mind");
    }

    @Test
    void shouldNotAskForAReviewWithANoteOfOtherWork() {
        item(ScmItemEvents.PULL_REQUEST, change);
        receive(edited(payload(On.ISSUE), "A note on the issue", reviewer));

        receive(command());

        assertThat(commands()).isEmpty();
        assertThat(stored()).containsEntry("issue_id", issue.getId()).containsEntry("body", "A note on the issue");
    }

    /** The event names no parent that it can prove, so it stores nothing and asks for nothing. */
    @ParameterizedTest
    @CsvSource({
        "merge_request, id",
        "merge_request, target_project_id",
        "project, id",
        "object_attributes, noteable_id",
        "object_attributes, project_id"
    })
    void shouldRefuseANoteThatContradictsItsParent(String object, String field) {
        item(ScmItemEvents.PULL_REQUEST, change);
        var other = command();
        ((ObjectNode) other.get(object)).put(field, 999_999L);
        var none = command();
        ((ObjectNode) none.get(object)).remove(field);

        receive(other);
        receive(none);

        assertThat(commands()).isEmpty();
        assertThat(rows()).isZero();
    }

    // Reviews

    /** The approval is GitLab's own state. A comment of the approver does not take it back. */
    @ParameterizedTest
    @EnumSource(names = {"MERGE_REQUEST", "CHANGES"})
    void shouldKeepAnApprovalWhenTheApproverCommentsWhileSomeoneElseRequestsChanges(On on) {
        var approval = new Approval();
        approval.setMergeRequest(change);
        approval.setUser(reviewer);
        approvals.saveAndFlush(approval);
        var payload = payload(on);
        ((ObjectNode) payload.get("merge_request")).put("detailed_merge_status", "requested_changes");

        receive(payload);

        assertThat(approvals.findByMergeRequest_Id(change.getId()))
                .singleElement()
                .satisfies(kept -> assertThat(kept.getWithdrawnAt()).isNull());
    }

    @Test
    void shouldRecordTheReviewOfALineCommentOnceAtTheCommitItWasWrittenOn() {
        item(ScmItemEvents.PULL_REQUEST, change);

        receive(reviewed());

        var recorded = reviews();
        assertThat(recorded)
                .singleElement()
                .satisfies(review -> assertThat((String) review.get("item_version"))
                        .startsWith("scm.pull_request_review:v1:" + "b".repeat(40) + ":" + HOOK_HEAD + ":" + REVIEWED
                                + ":"));

        // The note is edited and read again after a push. It is still the review of its first commit.
        setHead("d".repeat(40));
        receive(edited(reviewed(), "Other words", reviewer));
        read(noteId);
        read(noteId);

        assertThat(reviews()).isEqualTo(recorded);
    }

    /** Only the event of a new note that names its first commit proves what was reviewed. An empty value is no field. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "null",
                "[]",
                "{}",
                "{\"head_sha\": null}",
                "{\"head_sha\": {\"id\": \"11499a581bf88090fa5e0abbf6d73e10e6fb56a7\"}}",
                "{\"head_sha\": \"main\"}"
            })
    void shouldGiveAReviewNoVersionWhenTheEventNamesNoFirstCommit(String originalPosition) {
        item(ScmItemEvents.PULL_REQUEST, change);
        var payload = reviewed();
        if (originalPosition.isEmpty()) attributes(payload).remove("original_position");
        else attributes(payload).set("original_position", mapper.readTree(originalPosition));

        receive(payload);

        assertThat(rows()).isOne();
        assertWithheldOnce();
    }

    @Test
    void shouldGiveAReviewNoVersionWhileTheStoredHeadIsNotTheHeadOfItsEvent() {
        item(ScmItemEvents.PULL_REQUEST, change);
        setHead("d".repeat(40));

        receive(reviewed());

        assertWithheldOnce();
    }

    @Test
    void shouldRecordAReviewThatOnlyTheSyncReadOnceAndWithoutAVersion() {
        item(ScmItemEvents.PULL_REQUEST, change);

        read(noteId);
        read(noteId);

        assertWithheldOnce();
    }

    private void assertWithheldOnce() {
        assertThat(reviews()).singleElement().satisfies(review -> {
            assertThat(review.get("item_version")).isNull();
            assertThat(review.get("state")).isEqualTo("WITHHELD");
            assertThat(review.get("reason")).isEqualTo("OCCASION_EVIDENCE_UNAVAILABLE");
        });
    }

    private List<Map<String, @Nullable Object>> reviews() {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT id, item_version, state, reason FROM review_occasion"
                                + " WHERE name = 'scm.pull_request_review.submitted' AND workspace_id = ?",
                        workspaceId);
    }

    private List<BotCommandReceivedEvent> commands() {
        return events.of(BotCommandReceivedEvent.class, BotCommandReceivedEvent::workspaceId, workspaceId);
    }

    /** The recorded event of a new note, about the work of this test and by the reviewer. */
    private ObjectNode payload(On on) {
        var payload = (ObjectNode)
                read(on == On.ISSUE ? "gitlab/note.issue.create.json" : "gitlab/note.mergerequest.create.json");
        payload.put("project_id", project.getNativeId());
        ((ObjectNode) payload.get("project"))
                .put("id", project.getNativeId())
                .put("path_with_namespace", project.getPathWithNamespace());
        attributes(payload)
                .put("id", noteId)
                .put("discussion_id", discussionId)
                .put("author_id", reviewer.getNativeId())
                .put("project_id", project.getNativeId());
        by(payload, reviewer);
        name(
                payload,
                on,
                on == On.ISSUE ? issue.getNativeId() : change.getNativeId(),
                on == On.ISSUE ? issue.getIid() : change.getIid());
        if (on == On.CHANGES) {
            attributes(payload).put("type", "DiffNote").set("position", position(REVIEWED));
        }
        return payload;
    }

    /** A new line comment that names the commit it was written on. */
    private ObjectNode reviewed() {
        var payload = payload(On.CHANGES);
        attributes(payload).set("original_position", position(REVIEWED));
        return payload;
    }

    private ObjectNode command() {
        var payload = payload(On.MERGE_REQUEST);
        attributes(payload).put("note", "/hephaestus review");
        return payload;
    }

    private ObjectNode position(String head) {
        return mapper.createObjectNode()
                .put("position_type", "text")
                .put("new_path", "src/auth.ts")
                .put("old_path", "src/auth.ts")
                .put("new_line", 12)
                .put("base_sha", "a".repeat(40))
                .put("start_sha", "a".repeat(40))
                .put("head_sha", head);
    }

    /** The same note after {@code editor} changed it. */
    private static ObjectNode edited(ObjectNode payload, String words, User editor) {
        attributes(payload)
                .put("action", "update")
                .put("note", words)
                .put("updated_at", AT.plusSeconds(3600).toString());
        by(payload, editor);
        return payload;
    }

    private static void by(ObjectNode payload, User person) {
        payload.putObject("user")
                .put("id", person.getNativeId())
                .put("username", person.getLogin())
                .put("name", person.getLogin())
                .put("avatar_url", "");
    }

    /** Lets the event name this issue or merge request, which the author of the test's work opened. */
    private void name(ObjectNode payload, On on, long nativeId, int iid) {
        var parent = (ObjectNode) payload.get(on == On.ISSUE ? "issue" : "merge_request");
        parent.put("id", nativeId)
                .put("iid", iid)
                .put("author_id", author.getNativeId())
                .put(on == On.ISSUE ? "project_id" : "target_project_id", project.getNativeId());
        attributes(payload).put("noteable_id", nativeId);
    }

    private static ObjectNode attributes(ObjectNode payload) {
        return (ObjectNode) payload.get("object_attributes");
    }

    private JsonNode read(String fixture) {
        try {
            return mapper.readTree(new ClassPathResource(fixture).getContentAsByteArray());
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    /** Delivers the event on the connection of the workspace, as the inbox does. */
    private void receive(ObjectNode payload) {
        var event = mapper.treeToValue(payload, GitLabNoteEventDTO.class);
        new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        connectionSettings,
                        admission,
                        mapper,
                        transactions,
                        "https://gitlab.example.test",
                        proofs)
                .handle(
                        workspaces.findById(workspaceId).orElseThrow(),
                        project,
                        event,
                        () -> TestEventAttempt.handleIn(
                                workspaceId,
                                connectionId,
                                handler,
                                event,
                                new TestEventAttempt(Instant.now(), transactions, false)));
    }

    /** Reads the line comment with a sync. */
    private void read(long nativeId) {
        Map<String, Object> note = Map.of(
                "id", "gid://gitlab/DiffNote/" + nativeId,
                "body", "Words from the sync",
                "createdAt", AT.toString(),
                "updatedAt", AT.plusSeconds(7200).toString(),
                "author", Map.of("id", "gid://gitlab/User/" + reviewer.getNativeId(), "username", reviewer.getLogin()),
                "position", Map.of("filePath", "src/auth.ts", "newPath", "src/auth.ts", "newLine", 12));
        var discussion = Objects.requireNonNull(ReadDiscussion.from(Map.of(
                "id",
                "gid://gitlab/Discussion/" + discussionId,
                "resolved",
                false,
                "notes",
                Map.of("nodes", List.of(note)))));
        transactions.executeWithoutResult(
                status -> writer.store(discussion, change.getId(), workspaceId, connectionId, null));
    }

    private void setHead(String head) {
        jdbc.update("UPDATE gitlab.merge_request SET head_sha = ? WHERE id = ?", head, change.getId());
    }

    private void erase(User person) {
        databaseTestUtils.erase(providerId, String.valueOf(person.getNativeId()), null);
    }

    private void delete(GitLabDeletedItem.Kind kind, long nativeId) {
        transactions.executeWithoutResult(status -> deletedItems.add(project.getId(), kind, List.of(nativeId)));
    }

    private static String table(On on) {
        return on == On.ISSUE ? "gitlab.issue" : "gitlab.merge_request";
    }

    private static String target(On on) {
        return on == On.CHANGES ? "review_comment" : "issue_comment";
    }

    private void fact(long workspace, On on, long target) {
        jdbc.update(
                """
                INSERT INTO activity_event(id, event_key, event_type, occurred_at, actor_id, workspace_id, target_type, target_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                "seeded:" + target,
                on == On.CHANGES ? "REVIEW_COMMENT_CREATED" : "COMMENT_CREATED",
                Timestamp.from(AT),
                author.getId(),
                workspace,
                target(on),
                target);
    }

    private Map<String, @Nullable Object> stored() {
        return jdbc.queryForMap(
                "SELECT id, author_id, body, issue_id, merge_request_id, new_path FROM gitlab.note"
                        + " WHERE provider_id = ? AND native_id = ?",
                providerId,
                noteId);
    }

    private int rows() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM gitlab.note WHERE provider_id = ? AND native_id = ?",
                Integer.class,
                providerId,
                noteId));
    }

    private void assertWithheld() {
        assertThat(stored()).containsEntry("author_id", null).containsEntry("body", null);
    }

    private void assertNoParentNorNote(On on, long parent) {
        assertThat(rows()).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM " + table(on) + " WHERE provider_id = ? AND native_id = ?",
                        Integer.class,
                        providerId,
                        parent))
                .isZero();
    }
}
