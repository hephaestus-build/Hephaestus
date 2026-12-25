package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.AbstractFeedbackIntegrationTest;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class ConversationalFeedbackDeliveryLoopIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    ConversationFeedbackTtlSweeper sweeper;

    @Autowired
    ConversationFeedbackTtlPurger purger;

    @Test
    void shouldExpireOnlyUnfencedReadyConversationFeedbackAndRetainItsHistory() {
        var unsent = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        var unknown = piece(FeedbackDestination.CONVERSATION, FeedbackState.UNCONFIRMED, null);
        UUID copyId = FeedbackIds.copy(unknown.getId(), FeedbackCopyKind.CHAT_TURN, 0);
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(copyId)
                .workspaceId(workspace.getId())
                .feedbackId(unknown.getId())
                .kind(FeedbackCopyKind.CHAT_TURN)
                .state(FeedbackCopyState.WRITE_STARTED)
                .writeStartedAt(AT)
                .writeKey(copyId.toString())
                .createdAt(AT)
                .build());
        sweeper.expireWorkspaceBefore(workspace.getId(), AT.plusSeconds(1));
        assertThat(feedback.findById(unsent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(feedback.findById(unsent.getId()).orElseThrow().getStopReason())
                .isEqualTo(FeedbackStopReason.CONVERSATION_EXPIRED);
        assertThat(feedback.findById(unknown.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(copies.findById(copyId).orElseThrow().getWriteStartedAt()).isEqualTo(AT);
    }

    @Test
    void shouldExpireTheOtherRowsWhenOneRowCannotExpire() {
        var first = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        var second = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        // Rows expire in id order, so the poisoned row is the one reached first.
        boolean firstIsReachedFirst =
                first.getId().toString().compareTo(second.getId().toString()) < 0;
        var poisoned = firstIsReachedFirst ? first : second;
        var healthy = firstIsReachedFirst ? second : first;
        // The database refuses the last statement of this row's transaction.
        ConversationFeedbackTtlPurger refusing = mock(ConversationFeedbackTtlPurger.class, delegatesTo(purger));
        doAnswer(call -> new TransactionTemplate(transactionManager).execute(status -> {
                    assertThat(purger.expire(workspace.getId(), poisoned.getId(), call.getArgument(2)))
                            .isOne();
                    return jdbc.queryForObject("SELECT 1 / 0", Integer.class);
                }))
                .when(refusing)
                .expire(eq(workspace.getId()), eq(poisoned.getId()), any());

        new ConversationFeedbackTtlSweeper(feedback, refusing, Clock.systemUTC())
                .expireWorkspaceBefore(workspace.getId(), AT.plusSeconds(1));

        assertThat(feedback.findById(poisoned.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
        var withheld = feedback.findById(healthy.getId()).orElseThrow();
        assertThat(withheld.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(withheld.getStopReason()).isEqualTo(FeedbackStopReason.CONVERSATION_EXPIRED);
    }
}
