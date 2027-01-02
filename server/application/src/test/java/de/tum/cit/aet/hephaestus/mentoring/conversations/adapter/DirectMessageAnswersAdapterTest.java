package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.contract.DirectMessageAnswers.Refusal;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.SwitchLevel;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What a tool learns from Mentoring about its direct messages. */
class DirectMessageAnswersAdapterTest extends BaseUnitTest {
    private final MentoringPermission permission = mock(MentoringPermission.class);
    private final ConversationReadinessQuery readiness = mock(ConversationReadinessQuery.class);
    private final ConversationAdmission admission = mock(ConversationAdmission.class);
    private final DirectMessageAnswersAdapter answers =
            new DirectMessageAnswersAdapter(permission, readiness, admission);

    @Test
    void shouldNameTheSwitchThatKeepsPrivateMessagesWithoutAnAnswer() {
        when(permission.off(1L, 5L, Conversations.PRIVATE)).thenReturn(Optional.of(SwitchLevel.CONNECTION));

        assertThat(answers.off(1L, 5L)).contains(Unanswered.OFF_FOR_CONNECTION);
    }

    @Test
    void shouldRefuseEverybodyOnlyWhileTheWorkspaceIsNotReady() {
        when(readiness.isReady(1L)).thenReturn(false).thenReturn(true);

        assertThat(answers.unavailable(1L)).contains(told(ConversationRefusal.UNAVAILABLE));
        assertThat(answers.unavailable(1L)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(ConversationRefusal.class)
    void shouldGiveAPersonTheReasonAndTheSentenceOfTheApp(ConversationRefusal refusal) {
        when(admission.refusal(1L, 20L, 5L)).thenReturn(Optional.of(refusal));

        assertThat(answers.refusal(1L, 20L, 5L)).contains(told(refusal));
    }

    private static Refusal told(ConversationRefusal refusal) {
        return new Refusal(refusal.reason(), refusal.userMessage());
    }
}
