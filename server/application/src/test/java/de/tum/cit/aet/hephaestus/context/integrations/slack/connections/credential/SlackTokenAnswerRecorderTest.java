package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialObservations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.TaskRejectedException;

class SlackTokenAnswerRecorderTest extends BaseUnitTest {

    private static final String TOKEN = "xoxb-stored";
    private static final SlackTokenEndedEvent ENDED = new SlackTokenEndedEvent(17L, new BearerToken(TOKEN, null));

    private final ConnectionProblemRecorder recorder = mock(ConnectionProblemRecorder.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final SlackTokenAnswers answers =
            new SlackTokenAnswerRecorder(new CredentialObservations(recorder, Runnable::run), events);

    @ParameterizedTest
    @CsvSource({"ACCEPTED,false", "REFUSED,true"})
    void shouldRecordWhetherSlackAcceptsTheTokenAndEndNothing(SlackTokenAnswer answer, boolean refused) {
        answers.answered(17L, TOKEN, answer);

        verify(recorder).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, refused);
        verifyNoInteractions(events);
    }

    @Test
    void shouldWarnAboutAnEndedTokenBeforeItPublishesTheEnd() {
        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        var order = inOrder(recorder, events);
        order.verify(recorder).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, true);
        order.verify(events).publishEvent(ENDED);
    }

    @Test
    void shouldNotFailTheCallerWhenTheCheckCannotStart() {
        doThrow(new TaskRejectedException("full")).when(events).publishEvent(ENDED);

        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(recorder).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, true);
    }

    @Test
    void shouldNotFailTheCallerWhenTheAnswerCannotBeRecorded() {
        doThrow(new IllegalStateException("no database"))
                .when(recorder)
                .observeCredential(any(), anyLong(), anyString(), anyBoolean());

        assertThatCode(() -> answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldLeaveTheTokenAloneForAnErrorAboutSomethingElse() {
        answers.answered(17L, TOKEN, SlackTokenAnswer.of("channel_not_found"));

        verifyNoInteractions(recorder, events);
    }
}
