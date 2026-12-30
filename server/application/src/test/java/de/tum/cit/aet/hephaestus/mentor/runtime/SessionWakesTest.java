package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.together.SessionWoken;
import java.time.Clock;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SessionWakesTest {
    private final JsonMapper json = new JsonMapper();
    private final RuntimeClient runtime = mock(RuntimeClient.class);
    private final MentorAbsorption absorption = mock(MentorAbsorption.class);
    private final SessionRecordRepository sessions = mock(SessionRecordRepository.class);
    private final SessionWakes wakes = new SessionWakes(
            runtime,
            absorption,
            sessions,
            mock(OwnerScope.class),
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.systemUTC());

    private void answer(String answer) {
        when(runtime.post(any(), anyLong(), any(), any(), anyLong(), any(), any(), any()))
                .thenReturn(json.readTree(answer));
    }

    @Test
    void shouldRecordTheSessionBeforeItsFirstEventAndNameTheWakeByItsId() {
        answer("{\"ok\":true,\"value\":{\"position\":1}}");
        var woken = new SessionWoken(11, "mentor:11/7");
        wakes.wake(woken);
        var body = ArgumentCaptor.forClass(JsonNode.class);
        var order = inOrder(sessions, runtime);
        order.verify(sessions).record("mentor:11/7", 11, 7L);
        order.verify(runtime)
                .post(
                        eq("event"),
                        eq(11L),
                        eq("session:mentor:11/7"),
                        eq("system"),
                        eq(1L),
                        eq("PERSONAL"),
                        eq(woken.id().toString()),
                        body.capture());
        assertThat(body.getValue().required("to").asString()).isEqualTo("mentor:11/7");
        assertThat(body.getValue().at("/body/kind").asString()).isEqualTo("wake");
        assertThat(body.getValue().at("/cause/source").asString()).isEqualTo("event");

        wakes.wake(new SessionWoken(11, "work:5"));
        verify(sessions).record("work:5", 11, null);
    }

    @Test
    void shouldRefuseASessionOfAnotherWorkspace() {
        assertThatThrownBy(() -> wakes.wake(new SessionWoken(11, "mentor:12/7")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(runtime, sessions);
    }

    @Test
    void shouldStopForAnErasedSessionAndRepeatForABusyRuntime() {
        answer("{\"ok\":false,\"reason\":\"gone\"}");
        assertThatCode(() -> wakes.wake(new SessionWoken(11, "work:5"))).doesNotThrowAnyException();
        answer("{\"ok\":false,\"reason\":\"unknown\"}");
        assertThatThrownBy(() -> wakes.wake(new SessionWoken(11, "work:5")))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldWaitWhileTheConversationsOfThePersonMove() {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(absorption)
                .check(11, 7);
        assertThatThrownBy(() -> wakes.wake(new SessionWoken(11, "mentor:11/7")))
                .isInstanceOf(ResponseStatusException.class);
        verify(runtime, never()).post(any(), anyLong(), any(), any(), anyLong(), any(), any(), any());
    }
}
