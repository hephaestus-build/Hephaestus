package de.tum.cit.aet.hephaestus.agent.conversation.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.conversation.weeklydigest.DigestAdmission;
import de.tum.cit.aet.hephaestus.agent.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationCopyOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationCopyReceipt;
import de.tum.cit.aet.hephaestus.practices.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

/**
 * A claim whose turn or conversation is gone between the claims read and the answer read is settled unconfirmed, and
 * nothing throws. The database cannot make that race happen on demand, so the read is stubbed.
 */
class ConversationReceiptSettlementTest extends BaseUnitTest {

    private static final long WORKSPACE = 7L;
    private static final long PERSON = 11L;

    @Mock
    private ConversationTurnService turns;

    @Mock
    private OwnerScope owners;

    @Mock
    private DigestAdmission digests;

    @Mock
    private ConversationClaims claims;

    @Mock
    private LlmUsageEventRepository usage;

    @Mock
    private ApplicationEventPublisher events;

    private ConversationReceiptAnswers answers;
    private ConversationTurnCompletion completion;

    @BeforeEach
    void setUp() {
        answers = new ConversationReceiptAnswers(turns, owners);
        completion = new ConversationTurnCompletion(
                turns, digests, claims, answers, usage, new SimpleMeterRegistry(), Clock.systemUTC(), events);
    }

    @Test
    void shouldReadNoAnswerWhenTheTurnIsGoneInTheSameRead() {
        UUID turnId = UUID.randomUUID();
        when(turns.findAnswer(WORKSPACE, turnId)).thenReturn(Optional.empty());

        assertThat(answers.shownIn(WORKSPACE, PERSON, turnId)).isEmpty();
    }

    @Test
    void shouldRecordTheClaimUnconfirmedAndNotThrowWhenTheAnswerCannotBeRead() {
        UUID turnId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-08T10:00:00Z");
        CopyWriteFence fence = new CopyWriteFence(UUID.randomUUID(), UUID.randomUUID(), turnId, now);
        when(claims.unsettledConversationClaims(eq(WORKSPACE), eq(turnId), any(), any()))
                .thenReturn(List.of(new ConversationClaims.Unsettled(fence, PERSON)));
        when(turns.findAnswer(WORKSPACE, turnId)).thenReturn(Optional.empty());
        when(turns.databaseNow()).thenReturn(now);

        completion.settle(new ConversationReceiptsDue(
                WORKSPACE,
                turnId,
                now.minusSeconds(60),
                now,
                Set.of(),
                Set.of(),
                ConversationCopyOutcome.FAILED,
                "unconfirmed",
                "failed"));

        ArgumentCaptor<ConversationCopyReceipt> receipt = ArgumentCaptor.forClass(ConversationCopyReceipt.class);
        verify(claims).recordConversationReceipt(eq(WORKSPACE), eq(fence), receipt.capture());
        assertThat(receipt.getValue().outcome()).isEqualTo(ConversationCopyOutcome.UNCONFIRMED);
        assertThat(receipt.getValue().conversationEntryId()).isNull();
        assertThat(receipt.getValue().reason()).isEqualTo(ConversationTurnCompletion.UNVERIFIABLE);
    }
}
