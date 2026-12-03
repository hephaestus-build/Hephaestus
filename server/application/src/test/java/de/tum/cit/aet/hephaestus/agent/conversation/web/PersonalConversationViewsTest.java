package de.tum.cit.aet.hephaestus.agent.conversation.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalConversationQuery;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PersonalConversationViewsTest {

    private final UUID place = UUID.randomUUID();
    private final UUID turnId = UUID.randomUUID();

    @Test
    void shouldKeepTheQuestionPageAndUseTheSharedUserKind() {
        var message = new PersonalConversationQuery.Message(
                UUID.randomUUID(), place, 1, false, "A question", "My goals", Instant.EPOCH, turn());
        var entry = PersonalConversationViews.entry(message);

        assertThat(entry.kind()).isEqualTo(ConversationEntryDTO.Kind.USER);
        assertThat(entry.pageContext()).isEqualTo("My goals");
        assertThat(entry.turnStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(entry.used()).isNull();
    }

    @Test
    void shouldKeepTheAnswerTurnAndReturnEmptyEvidenceLists() {
        var message = new PersonalConversationQuery.Message(
                UUID.randomUUID(), place, 2, true, "An answer", "My goals", Instant.EPOCH, turn());
        var entry = PersonalConversationViews.entry(message);

        assertThat(entry.kind()).isEqualTo(ConversationEntryDTO.Kind.ANSWER);
        assertThat(entry.turnId()).isEqualTo(turnId);
        assertThat(entry.pageContext()).isNull();
        assertThat(entry.links()).isEmpty();
        assertThat(entry.used()).satisfies(used -> {
            assertThat(used).isNotNull();
            var answerUse = Objects.requireNonNull(used);
            assertThat(answerUse.anchors()).isEmpty();
            assertThat(answerUse.refs()).isEmpty();
            assertThat(answerUse.askedFromPage()).isTrue();
        });
    }

    private PersonalConversationQuery.Turn turn() {
        return new PersonalConversationQuery.Turn(
                turnId, place, "client-event", PersonalConversationQuery.Status.QUEUED, 1, 3, Instant.EPOCH, null);
    }
}
