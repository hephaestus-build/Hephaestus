package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Every rejection of CARD-COMMANDS § 6 writes nothing (§ 12); {@code CardCommandServiceTest} has the erased person. */
class CardCommandRejectionsIntegrationTest extends AbstractCardCommandIntegrationTest {

    @Test
    void shouldRejectARevisionThatThePersonCheckedBeforeTheCardChanged() {
        prepare(true);
        var page = page();
        String staged = card(page).path("revision").asString();
        sender.send(workspace.getId(), feedbackId);
        assertThat(card(page).path("revision").asString()).isNotEqualTo(staged);
        long writes = writes();

        assertThat(rejected(send(page, UUID.randomUUID(), staged, "WITHDRAW")))
                .isEqualTo("card-command.rejected.stale-revision");
        assertThat(writes()).isEqualTo(writes);
    }

    @Test
    void shouldRejectACommandThatTheCardDoesNotAllowNow() {
        prepare(true);
        var page = page();
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        long writes = writes();

        assertThat(rejected(send(page, UUID.randomUUID(), card.path("revision").asString(), "WITHDRAW")))
                .isEqualTo("card-command.rejected.not-allowed-now");
        assertThat(writes()).isEqualTo(writes);
    }

    @Test
    void shouldRejectPostExactOnAPostedCopy() {
        var page = posted();
        long writes = writes();

        assertThat(rejected(send(
                        page, UUID.randomUUID(), card(page).path("revision").asString(), "POST_EXACT")))
                .isEqualTo("card-command.rejected.not-allowed-now");
        assertThat(writes()).isEqualTo(writes);
    }

    @Test
    void shouldRejectASecondCommandWhileOneIsPending() {
        var page = posted();
        accepted(send(page, UUID.randomUUID(), card(page).path("revision").asString(), "WITHDRAW"));
        var card = card(page);
        long writes = writes();

        assertThat(rejected(send(page, UUID.randomUUID(), card.path("revision").asString(), "WITHDRAW")))
                .isEqualTo("card-command.rejected.not-allowed-now");
        assertThat(writes()).isEqualTo(writes);
    }

    /** The ID of a command on another copy, as another review's card of the same work: a repeat on this copy reuses it. */
    @Test
    void shouldRejectAnOperationIdThatAnotherCommandOrCopyHas() {
        var page = posted();
        String revision = card(page).path("revision").asString();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, revision, "WITHDRAW"));
        var elsewhere = postedOnAnotherReview();
        String elsewhereRevision = card(elsewhere).path("revision").asString();
        long writes = writes();

        assertThat(rejected(send(page, operationId, revision, "POST_EXACT")))
                .isEqualTo("card-command.rejected.operation-id-reused");
        assertThat(rejected(send(elsewhere, operationId, elsewhereRevision, "WITHDRAW")))
                .isEqualTo("card-command.rejected.operation-id-reused");
        commandOf(elsewhere, operationId).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(writes()).isEqualTo(writes);
    }

    @Test
    void shouldAnswerBadRequestForAProblemThatTheCommandDoesNotTakeOrAMissingField() {
        var page = posted();
        String revision = card(page).path("revision").asString();
        long writes = writes();

        send(page, UUID.randomUUID(), revision, "WITHDRAW", UUID.randomUUID())
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        send(page, UUID.randomUUID(), revision, "EXCLUDE_PROBLEM")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        send(page, UUID.randomUUID(), " ", "WITHDRAW")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        for (var body : List.of(
                Map.of("revision", revision, "command", "WITHDRAW"),
                Map.of("operationId", UUID.randomUUID(), "revision", revision, "command", "UNKNOWN"))) {
            client.post()
                    .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + page
                            + "/card/commands")
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
        assertThat(writes()).isEqualTo(writes);
    }
}
