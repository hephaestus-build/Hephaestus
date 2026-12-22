package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.egress.RestoreBarrierQuery;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;

class SlackTokenAnswerRecorderTest extends BaseUnitTest {

    private static final String TOKEN = "xoxb-stored";

    private final IntegrationAttention attention = mock(IntegrationAttention.class);
    private final SlackRemoval removal = mock(SlackRemoval.class);
    private final RestoreBarrierQuery restore = mock(RestoreBarrierQuery.class);

    private SlackTokenAnswers recorder(@Nullable SlackRemoval check, TaskExecutor checks) {
        var beans = new StaticListableBeanFactory();
        if (check != null) beans.addBean("removal", check);
        return new SlackTokenAnswerRecorder(
                attention, beans.getBeanProvider(SlackRemoval.class), restore, Runnable::run, checks);
    }

    @ParameterizedTest
    @CsvSource({"ACCEPTED,false", "REFUSED,true"})
    void shouldRecordWhetherSlackAcceptsTheTokenAndEndNothing(SlackTokenAnswer answer, boolean refused) {
        recorder(removal, Runnable::run).answered(17L, TOKEN, answer);

        verify(attention).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, refused);
        verifyNoInteractions(removal);
    }

    @Test
    void shouldStartTheRemovalCheckInsteadOfAWarningForAnEndedToken() {
        recorder(removal, Runnable::run).answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(removal).onEndedToken(17L, new BearerToken(TOKEN, null));
        verifyNoInteractions(attention);
    }

    @Test
    void shouldOnlyWarnAboutAnEndedTokenWhileARestoreHoldsSends() {
        when(restore.isUp()).thenReturn(true, false);
        var answers = recorder(removal, Runnable::run);

        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(attention).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, true);
        verifyNoInteractions(removal);

        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(removal).onEndedToken(17L, new BearerToken(TOKEN, null));
    }

    @Test
    void shouldWarnWhenTheRemovalCheckFailsOrIsAbsent() {
        doThrow(new IllegalStateException("no answer")).when(removal).onEndedToken(17L, new BearerToken(TOKEN, null));

        recorder(removal, Runnable::run).answered(17L, TOKEN, SlackTokenAnswer.ENDED);
        recorder(null, Runnable::run).answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(attention, times(2)).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, true);
    }

    @Test
    void shouldWarnWhenTheRemovalCheckCannotStart() {
        var full = new AtomicBoolean(true);
        var answers = recorder(removal, task -> {
            if (full.get()) throw new TaskRejectedException("full");
            task.run();
        });

        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(attention).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, true);
        verifyNoInteractions(removal);

        full.set(false);
        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(removal).onEndedToken(17L, new BearerToken(TOKEN, null));
    }

    @Test
    void shouldCheckAWorkspaceOnceAtATime() {
        var waiting = new ArrayList<Runnable>();
        var answers = recorder(removal, waiting::add);
        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);
        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);
        answers.answered(18L, TOKEN, SlackTokenAnswer.ENDED);
        assertThat(waiting).hasSize(2);

        waiting.forEach(Runnable::run);
        answers.answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        assertThat(waiting).hasSize(3);
    }

    @Test
    void shouldLeaveTheTokenAloneForAnErrorAboutSomethingElse() {
        recorder(removal, Runnable::run).answered(17L, TOKEN, SlackTokenAnswer.of("channel_not_found"));

        verifyNoInteractions(attention, removal);
    }
}
