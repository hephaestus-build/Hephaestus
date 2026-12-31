package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.GitLabDiscussionWriter.Stored;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntSupplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** A read discussion in GitLab's own tables: who started it, who was erased, and whose activity it is. */
class GitLabNoteIntegrationTest extends GitLabTablesIntegrationTest {
    private static final Instant AT = Instant.parse("2026-04-16T09:30:00Z");

    @Autowired
    private GitLabDiscussionWriter writer;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SharedEventRecorder events;

    private final String discussionId =
            "gid://gitlab/Discussion/" + UUID.randomUUID().toString().replace("-", "");
    private final long first = nativeId();
    private final long second = nativeId();
    private MergeRequest change;

    @BeforeEach
    void openAMergeRequest() {
        var owner = users.saveAndFlush(TestUserFactory.createUser(
                nativeId(),
                "owner-" + UUID.randomUUID(),
                providers.findById(providerId).orElseThrow()));
        change = mergeRequest(4, true);
        change.setAuthor(owner);
        change = mergeRequests.saveAndFlush(change);
    }

    @Test
    void shouldReportOnlyTheStarterAsAReviewWhenADiscussionIsRead() {
        assertThat(read(starter(), reply())).isEqualTo(new Stored(2, 0));

        assertThat(rows())
                .extracting(row -> row.get("native_id"), row -> row.get("body"), row -> row.get("author_id"))
                .containsExactly(tuple(first, "Original", author.getId()), tuple(second, "Reply", reviewer.getId()));
        assertThat(discussionsOfChange()).isOne();
        assertThat(reviewers()).containsExactly(author.getId());
        assertThat(events.of(
                        ScmDomainEvent.ReviewSubmitted.class,
                        event -> event.review().id(),
                        discussionRow()))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.review().pullRequestId()).isEqualTo(change.getId());
                    assertThat(event.context().scopeId()).isEqualTo(workspaceId);
                });
    }

    /** An erased person's new note is stored nowhere, so the reply is the first note and starts the review (#6206). */
    @Test
    void shouldStoreOnlyTheReplyOfADiscussionThatAnErasedPersonStarted() {
        erase(author);

        assertThat(read(starter(), reply())).isEqualTo(new Stored(1, 0));

        assertThat(rows()).extracting(row -> row.get("native_id")).containsExactly(second);
        assertThat(discussionsOfChange()).isOne();
        assertThat(reviewers()).containsExactly(reviewer.getId());
    }

    /** The erasure leaves the first note its place and no words, so the reply to it stays a reply (#6206). */
    @Test
    void shouldKeepAWithheldStarterThatTheReplyAnswers() {
        read(starter(), reply());
        erase(author);
        jdbc.update(
                "UPDATE gitlab.note SET authored_text_erased = TRUE WHERE provider_id = ? AND native_id = ?",
                providerId,
                first);

        assertThat(read(starter(), reply())).isEqualTo(new Stored(1, 0));

        assertWithheld(first);
        assertThat(rows()).extracting(row -> row.get("native_id")).containsExactly(first, second);
        assertThat(discussionsOfChange()).isOne();
        assertThat(reviewers()).isEmpty();
    }

    /**
     * An earlier release stored a note under the person who edited it, where the erasure of its author did not find it.
     * The next read withholds it, and every workspace loses its facts about the note and the review (#6206).
     */
    @Test
    void shouldWithholdANoteStoredUnderItsEditorWhenAReadNamesItsErasedAuthor() {
        read(note(first, reviewer, "Original", AT));
        erase(author);

        assertThat(read(starter())).isEqualTo(new Stored(0, 0));

        assertWithheld(first);
        assertThat(discussionsOfChange()).isOne();
    }

    @Test
    void shouldClearTheGapWhenADiscussionReadIsWhole() {
        assertThat(inTransaction(() -> mergeRequests.recordUnstoredNote(change.getId(), UnstoredNotes.REFUSED)))
                .isOne();

        assertThat(inTransaction(() -> mergeRequests.recordDiscussions(
                        change.getId(), true, UnstoredNotes.NONE, UnstoredNotes.REFUSED)))
                .isOne();

        var stored = mergeRequests.findById(change.getId()).orElseThrow();
        assertThat(stored.getDiscussionsUnstoredNotes()).isEqualTo(UnstoredNotes.NONE);
        assertThat(stored.hasUnstoredNotes()).isFalse();
    }

    private Map<String, Object> starter() {
        return note(first, author, "Original", AT);
    }

    private Map<String, Object> reply() {
        return note(second, reviewer, "Reply", AT.plusSeconds(1));
    }

    /** A note as GraphQL gives it. A reply names no place of its own. */
    private Map<String, Object> note(long nativeId, User writer, String body, Instant createdAt) {
        var note = new HashMap<String, Object>(Map.of(
                "id",
                "gid://gitlab/DiffNote/" + nativeId,
                "body",
                body,
                "createdAt",
                createdAt.toString(),
                "system",
                false,
                "internal",
                false,
                "author",
                Map.of("id", "gid://gitlab/User/" + writer.getNativeId(), "username", writer.getLogin())));
        if (nativeId == first)
            note.put("position", Map.of("filePath", "Files.java", "newPath", "Files.java", "newLine", 3));
        return note;
    }

    @SafeVarargs
    private Stored read(Map<String, Object>... notes) {
        var discussion = Objects.requireNonNull(ReadDiscussion.from(
                Map.of("id", discussionId, "resolved", false, "notes", Map.of("nodes", List.of(notes)))));
        return Objects.requireNonNull(transactions.execute(
                status -> writer.store(discussion, change.getId(), workspaceId, connectionId, change.getHeadSha())));
    }

    private void erase(User person) {
        databaseTestUtils.erase(providerId, String.valueOf(person.getNativeId()), null);
    }

    private int inTransaction(IntSupplier write) {
        return Objects.requireNonNull(transactions.execute(status -> write.getAsInt()));
    }

    private List<Map<String, @Nullable Object>> rows() {
        return jdbc.queryForList(
                "SELECT native_id, body, author_id FROM gitlab.note WHERE merge_request_id = ? ORDER BY created_at",
                change.getId());
    }

    private void assertWithheld(long nativeId) {
        assertThat(rows())
                .filteredOn(row -> Objects.equals(row.get("native_id"), nativeId))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("body")).isNull();
                    assertThat(row.get("author_id")).isNull();
                });
    }

    /** Whose review each discussion of the merge request stands for. */
    private List<Long> reviewers() {
        return notes.findStartingOn(change.getId()).stream()
                .map(note -> Objects.requireNonNull(note.getAuthor()).getId())
                .toList();
    }

    private int discussionsOfChange() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM gitlab.discussion WHERE merge_request_id = ?", Integer.class, change.getId()));
    }

    private long discussionRow() {
        return discussions.find(change.getId(), discussionId).orElseThrow().getId();
    }

    private long noteRow(long nativeId) {
        return notes.findByProviderIdAndNativeId(providerId, nativeId)
                .orElseThrow()
                .getId();
    }
}
