package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SessionEvaluationWorkTest {
    private static final String ADDRESS = "shared:42";

    private final JsonMapper json = new JsonMapper();
    private final RuntimeClient client = mock(RuntimeClient.class);
    private final PersonalSessionRuntime runtime = mock(PersonalSessionRuntime.class);
    private final SessionRecordRepository sessions = mock(SessionRecordRepository.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final SessionEvaluationWork work = new SessionEvaluationWork(
            runtime, sessions, owners, new TransactionTemplate(mock(PlatformTransactionManager.class)));

    @BeforeEach
    void session() {
        doAnswer(call -> {
                    call.getArgument(1, Runnable.class).run();
                    return null;
                })
                .when(owners)
                .inWorkspaceJob(eq(7L), any());
        when(sessions.findAddresses(7)).thenReturn(List.of(ADDRESS));
        when(runtime.isPresent()).thenReturn(true);
        when(runtime.requireClient()).thenReturn(client);
    }

    private void answers(String answer) {
        when(client.post(any(), anyLong(), any(), any(), any(), any())).thenReturn(json.readTree(answer));
    }

    private static EvaluationWork.Item blocks(String state) {
        return new EvaluationWork.Item("session", ADDRESS, state, null);
    }

    @Test
    void shouldBlockWhileTheSessionHasSomethingOpen() {
        answers("{\"ok\":true,\"value\":{\"state\":\"running\"}}");
        assertThat(work.items(List.of(7L))).containsExactly(blocks("running"));
        verify(client).post("control", 7, "session:shared:42", "system", "status", json.readTree("""
                                {"owner":{"kind":"session","address":"shared:42"},"op":"status","generation":1}
                                """));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"ok\":true,\"value\":{\"state\":\"waiting\"}}",
                "{\"ok\":true,\"value\":{\"state\":\"canceled\"}}",
                "{\"ok\":false,\"reason\":\"gone\"}"
            })
    void shouldNotBlockWhenNothingIsOpen(String answer) {
        answers(answer);
        assertThat(work.items(List.of(7L))).isEmpty();
    }

    @Test
    void shouldBlockWhenNobodyKnowsTheState() {
        answers("{\"ok\":false,\"reason\":\"conflict\"}");
        assertThat(work.items(List.of(7L))).containsExactly(blocks("UNKNOWN"));
        when(client.post(any(), anyLong(), any(), any(), any(), any()))
                .thenThrow(new ResourceAccessException("unreachable"));
        assertThat(work.items(List.of(7L))).containsExactly(blocks("UNKNOWN"));
        when(runtime.isPresent()).thenReturn(false);
        assertThat(work.items(List.of(7L))).containsExactly(blocks("UNKNOWN"));
    }
}
