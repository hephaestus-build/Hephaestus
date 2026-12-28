package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Which team threads and messages the database admits, how a message changes, and how both go (ADR 0165).
 */
class TeamMessageStorageIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Test
    void shouldAdmitOnlyATeamReviewOfTheThreadsOwnTeamAndWorkspace() {
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        Place elsewhere = place();
        UUID theirTeam = team(elsewhere, account(elsewhere, Account.Status.ACTIVE));

        for (UUID refused : new UUID[] {
            review(place, "PERSONAL", null, "ITEM_REVISION"),
            review(place, "OPERATIONAL", null, "ITEM_REVISION"),
            teamReview(place, otherTeam),
            teamReview(elsewhere, theirTeam)
        }) {
            assertRefused(() -> thread(place, team, refused));
        }
        UUID ownReview = teamReview(place, team);
        assertRefused(() -> thread(elsewhere, team, ownReview));
        assertRefused(() -> thread(place, theirTeam, ownReview));
        assertThat(threads(team)).isOne();
    }

    @Test
    void shouldKeepOneThreadForEachReview() {
        UUID review = teamReview(place, team);
        thread(place, team, review);

        assertRefused(() -> thread(place, team, review));
    }

    @Test
    void shouldRefuseAThreadOfAnotherKindWithoutAReviewOrWithANegativePosition() {
        UUID review = teamReview(place, team);

        assertRefused(() -> insertThread(UUID.randomUUID(), place, team, "TOPIC", review, 0));
        assertRefused(() -> insertThread(UUID.randomUUID(), place, team, "REVIEW", null, 0));
        assertRefused(() -> insertThread(UUID.randomUUID(), place, team, "REVIEW", review, -1));
    }

    @Test
    void shouldChangeAThreadOnlyByRaisingItsLastPosition() {
        assertThat(jdbc.update("UPDATE team_thread SET last_seq = 3 WHERE id = ?", thread))
                .isOne();

        UUID otherReview = teamReview(place, team);
        for (String change : new String[] {
            "last_seq = 3",
            "last_seq = 2",
            "last_seq = 4, created_at = created_at + interval '1 second'",
            "last_seq = 4, review_id = '" + otherReview + "'",
            "created_at = created_at + interval '1 second'"
        }) {
            assertRefused(() -> jdbc.update("UPDATE team_thread SET " + change + " WHERE id = ?", thread));
        }
    }

    @Test
    void shouldAdmitAThreadForAnEarlierReviewOfATeamThatWasRemoved() {
        UUID review = teamReview(place, team);
        remove(team);

        thread(place, team, review);

        assertThat(threads(team)).isEqualTo(2);
    }

    @Test
    void shouldKeepAMessageInItsThreadsTeamAndWorkspace() {
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        Place elsewhere = place();
        var outside = composed();

        assertInsertRefused(with(outside, "team_id", otherTeam));
        assertInsertRefused(with(outside, "workspace_id", elsewhere.id()));
        assertInsertRefused(with(composed(), "seq", 0));
    }

    @Test
    void shouldRefuseAMessageOfAnotherKindOrWithoutItsRequestAndStatus() {
        for (String kind : new String[] {"MEMBER", "ANSWER", "TOPIC"}) {
            assertInsertRefused(with(composed(), "kind", kind));
        }
        assertInsertRefused(with(composed(), "request_id", null));
        assertInsertRefused(with(composed(), "status", null));
        assertInsertRefused(with(composed(), "status", "STALE"));
    }

    @Test
    void shouldRequireTheBodyAndItsDigestOfAComposedMessage() {
        assertInsertRefused(with(composed(), "body", null));
        assertInsertRefused(with(composed(), "body_digest", null));
        assertInsertRefused(with(composed(), "body_digest", "A".repeat(64)));
        assertInsertRefused(with(composed(), "body_digest", "a".repeat(63)));
    }

    @Test
    void shouldKeepAMessageThatWasNotComposedFreeOfContent() {
        var empty = with(with(composed(), "status", "NOT_COMPOSED"), "body", null);
        empty = with(empty, "body_digest", null);

        for (var content : List.of(with(empty, "body", "text"), with(empty, "body_digest", DIGEST))) {
            assertInsertRefused(content);
        }
        insert(empty);
    }

    @Test
    void shouldKeepOneReviewFeedbackInAThreadAndOneMessageForARequest() {
        var first = composed();
        insert(first);

        assertInsertRefused(with(composed(), "seq", 2));
        assertInsertRefused(with(composedElsewhere(), "request_id", first.get("request_id")));
    }

    @Test
    void shouldRefuseEveryChangeOfAMentorMessageButItsRedaction() {
        UUID message = insert(composed());

        for (String change : new String[] {"body = 'Edited'", "seq = 2", "redacted_at = now()"}) {
            assertRefused(() -> set(message, change));
            assertRefused(() -> marked(() -> set(message, change)));
        }
        assertRefused(() -> marked(() ->
                set(message, "body = NULL, body_digest = NULL, redacted_at = now(), request_id = gen_random_uuid()")));
    }

    @Test
    void shouldRefuseARedactionOfAMentorMessageWithoutTheFunctionsMark() {
        UUID message = insert(composed());
        var before = row(message);

        assertRefused(() -> set(message, "body = NULL, body_digest = NULL, redacted_at = now()"));

        assertThat(row(message)).isEqualTo(before);
    }

    @Test
    void shouldRedactAMarkedMessageOnceAndKeepItsPlace() {
        UUID message = insert(composed());
        var before = row(message);

        redact(message);

        var after = row(message);
        assertThat(after)
                .containsEntry("body", null)
                .containsEntry("body_digest", null)
                .doesNotContainEntry("redacted_at", null);
        for (String column : new String[] {"body", "body_digest", "redacted_at"}) {
            before.remove(column);
            after.remove(column);
        }
        assertThat(after).isEqualTo(before);
        assertRefused(() -> marked(() -> set(message, "redacted_at = redacted_at + interval '1 second'")));
    }

    @Test
    void shouldDeleteTheDiscussionsOfADeletedTeamOnly() {
        insert(composed());
        UUID otherTeam = team(place, author);
        UUID otherThread = thread(place, otherTeam, teamReview(place, otherTeam));
        insert(with(with(composed(), "team_id", otherTeam), "thread_id", otherThread));

        jdbc.update("DELETE FROM project_team WHERE id = ?", team);

        assertThat(threads(team)).isZero();
        assertThat(count("team_id", team)).isZero();
        assertThat(count("team_id", otherTeam)).isOne();
    }

    @Test
    void shouldDeleteTheDiscussionsOfAPurgedWorkspace() {
        insert(composed());

        lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug());

        assertThat(threads(team)).isZero();
        assertThat(count("team_id", team)).isZero();
    }

    @Test
    void shouldDeleteAThreadAndItsMessagesWithItsReview() {
        UUID review = teamReview(place, team);
        UUID gone = thread(place, team, review);
        insert(with(composed(), "thread_id", gone));
        insert(composed());

        jdbc.update("DELETE FROM review WHERE id = ?", review);

        assertThat(count("thread_id", gone)).isZero();
        assertThat(threads(team)).isOne();
        assertThat(count("thread_id", thread)).isOne();
    }
}
