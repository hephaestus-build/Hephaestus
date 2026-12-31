package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.actions.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class SlackConversationProjectorTest extends BaseUnitTest {

    /** A payload without an account reads as account 0: the projector binds no owner and reads nothing. */
    @Test
    void shouldBindNoOwnerAndReadNothingWhenTheChangeNamesNoAccount() {
        var messages = mock(ConversationSlackMessages.class);
        var owners = mock(OwnerScope.class);
        var transactions = mock(PlatformTransactionManager.class);
        var executor = mock(ActionExecutor.class);

        new SlackConversationProjector(messages, mock(ConversationSlackReplies.class), executor, owners, transactions)
                .turnChanged(new ConversationLedgerEvents.TurnChanged(
                        1L,
                        UUID.randomUUID(),
                        0L,
                        UUID.randomUUID(),
                        ConversationTurn.Status.DONE,
                        ConversationTurn.Surface.SLACK,
                        1));

        verifyNoInteractions(owners, transactions, messages, executor);
    }
}
