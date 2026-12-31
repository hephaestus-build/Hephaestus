package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.mentoring.together.SessionSubject;
import java.time.Clock;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SessionSubjectsTest {
    private static void change(String answer, SessionSubject event) {
        new SessionSubjects(new RuntimeRequests(answer).runtime(), Clock.systemUTC()).change(event);
    }

    @ParameterizedTest
    @ValueSource(strings = {"work:5", "mentor:11/7"})
    void shouldTellTheSessionWhoWasErasedAndWhoTookOverAnAccount(String session) {
        var requests = new RuntimeRequests("{\"ok\":true,\"value\":{\"position\":1}}");
        var subjects = new SessionSubjects(requests.runtime(), Clock.systemUTC());
        var claimed = SessionSubject.claimed(11, session, "tool:80", "8");
        var erased = SessionSubject.erased(11, session, "8");
        subjects.change(claimed);
        subjects.change(erased);
        var body = ArgumentCaptor.forClass(JsonNode.class);
        for (var event : new SessionSubject[] {claimed, erased})
            verify(requests.client)
                    .post(
                            eq("event"),
                            eq(11L),
                            eq("session:" + session),
                            eq("system"),
                            eq(event.id().toString()),
                            body.capture());
        var json = new JsonMapper();
        assertThat(body.getAllValues())
                .extracting(one -> one.required("body"))
                .containsExactly(
                        json.readTree("{\"kind\":\"rename\",\"subject\":\"tool:80\",\"now\":\"8\"}"),
                        json.readTree("{\"kind\":\"erase\",\"subject\":\"8\"}"));
    }

    @Test
    void shouldStayOpenUntilTheSessionConfirmsOrIsErased() {
        var event = SessionSubject.erased(11, "work:5", "8");
        assertThatThrownBy(() -> change("{\"ok\":false,\"reason\":\"conflict\"}", event))
                .isInstanceOf(ResponseStatusException.class);
        assertThatCode(() -> change("{\"ok\":false,\"reason\":\"gone\"}", event))
                .doesNotThrowAnyException();
    }
}
