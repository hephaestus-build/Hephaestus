package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionWriter.Stored;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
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
                providers.findById(serverId).orElseThrow()));
        change = mergeRequest(4, true);
        change.setAuthor(owner);
        change = mergeRequests.saveAndFlush(change);
    }

    @Test
    void shouldKeepTheStarterAndReplyAsCommentsWhenADiscussionIsRead() {
        assertThat(read(starter(), reply())).isEqualTo(new Stored(2, 0));

        assertThat(rows())
                .extracting(row -> row.get("native_id"), row -> row.get("body"), row -> row.get("author_id"))
                .containsExactly(tuple(first, "Original", author.getId()), tuple(second, "Reply", reviewer.getId()));
        assertThat(discussionsOfChange()).isOne();
        assertThat(events.of(
                        ScmDomainEvent.ReviewCommentCreated.class,
                        ScmDomainEvent.ReviewCommentCreated::pullRequestId,
                        change.getId()))
                .hasSize(2);
        assertThat(events.inRepository(ScmDomainEvent.ReviewSubmitted.class, project.getId()))
                .isEmpty();
    }

    /** An erased person's new note is stored nowhere, so the reply is the first stored note (#6206). */
    @Test
    void shouldStoreOnlyTheReplyOfADiscussionThatAnErasedPersonStarted() {
        erase(author);

        assertThat(read(starter(), reply())).isEqualTo(new Stored(1, 0));

        assertThat(rows()).extracting(row -> row.get("native_id")).containsExactly(second);
        assertThat(discussionsOfChange()).isOne();
        assertThat(rows().getFirst().get("author_id")).isEqualTo(reviewer.getId());
    }

    /** The erasure leaves the first note its place and no words, so the reply to it stays a reply (#6206). */
    @Test
    void shouldKeepAWithheldStarterThatTheReplyAnswers() {
        read(starter(), reply());
        erase(author);
        jdbc.update(
                "UPDATE gitlab.note SET authored_text_erased = TRUE WHERE server_id = ? AND native_id = ?",
                serverId,
                first);

        assertThat(read(starter(), reply())).isEqualTo(new Stored(1, 0));

        assertWithheld(first);
        assertThat(rows()).extracting(row -> row.get("native_id")).containsExactly(first, second);
        assertThat(discussionsOfChange()).isOne();
        assertThat(rows().getLast().get("author_id")).isEqualTo(reviewer.getId());
    }

    /**
     * An earlier release stored a note under the person who edited it, where the erasure of its author did not find it.
     * The next read withholds the words and author (#6206).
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
    private Map<String, Object> note(long nativeId, ProviderUser writer, String body, Instant createdAt) {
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
    @SuppressWarnings("varargs") // it only reads the array
    private Stored read(Map<String, Object>... notes) {
        var discussion = Objects.requireNonNull(ReadDiscussion.from(
                Map.of("id", discussionId, "resolved", false, "notes", Map.of("nodes", List.of(notes)))));
        return Objects.requireNonNull(transactions.execute(
                status -> writer.store(discussion, change.getId(), workspaceId, connectionId, change.getHeadSha())));
    }

    private void erase(ProviderUser person) {
        databaseTestUtils.erase(serverId, String.valueOf(person.getNativeId()), null);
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

    private int discussionsOfChange() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM gitlab.discussion WHERE merge_request_id = ?", Integer.class, change.getId()));
    }
}
