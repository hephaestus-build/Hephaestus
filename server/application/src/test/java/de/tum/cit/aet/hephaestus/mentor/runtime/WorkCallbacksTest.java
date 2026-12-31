package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.mentor.together.OnWork;
import de.tum.cit.aet.hephaestus.reviews.contract.AnotherLook;
import de.tum.cit.aet.hephaestus.reviews.contract.AnotherLook.Answer;
import de.tum.cit.aet.hephaestus.reviews.contract.AnotherLook.Look;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class WorkCallbacksTest {
    private static final Binding SESSION = new Binding(11, "session:work:42", 0, 1, "OPERATIONAL");

    private final JsonMapper json = new JsonMapper();
    private final Members members = mock(Members.class);
    private final AnotherLook reviews = mock(AnotherLook.class);
    private final WorkspaceLocks workspaces = mock(WorkspaceLocks.class);
    private final OnWork work = mock(OnWork.class);
    private final WorkCallbacks callbacks = new WorkCallbacks(
            members,
            workspaces,
            Clock.systemUTC(),
            mock(SessionModel.class),
            mock(SessionCalls.class),
            reviews,
            work,
            new TransactionTemplate(mock(PlatformTransactionManager.class)));

    private JsonNode review(String item, String more) {
        return callbacks.invoke(SESSION, "review", json.readTree("""
                {"key":"call","item":"%s","question":"Is the retry safe?",%s}
                """.formatted(item, more)));
    }

    private static Look look(@Nullable String revision, String root) {
        return new Look(11, 42, "work:42", "call", revision, "Is the retry safe?", root);
    }

    @BeforeEach
    void serve() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(EnumSet.allOf(DataHandlingTier.class)));
    }

    @Test
    void shouldNameTheReviewByTheFirstCauseOfTheTurn() {
        var review = UUID.randomUUID();
        when(reviews.request(look("r1", "message-1"))).thenReturn(new Answer.Asked(review));
        when(reviews.request(look(null, "event-1"))).thenReturn(new Answer.Refused("Not now."));

        assertThat(review(
                        "42",
                        "\"revision\":\"r1\",\"cause\":{\"source\":\"person\",\"id\":\"7\",\"root\":\"message-1\"}"))
                .isEqualTo(json.readTree("{\"review\":\"" + review + "\"}"));
        assertThat(review("42", "\"cause\":{\"source\":\"event\",\"id\":\"event-1\"}"))
                .isEqualTo(json.readTree("{\"refused\":\"Not now.\"}"));
    }

    @Test
    void shouldAskForNoItemButItsOwnAndNotNameAPersonAsTheCause() {
        assertThatThrownBy(() -> review("43", "\"cause\":{\"source\":\"event\",\"id\":\"event-1\"}"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> review("42", "\"cause\":{\"source\":\"person\",\"id\":\"7\"}"))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldLetTheSessionDecideAboutARefusedRequestAlsoWithoutReviewsAndModel() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.SWITCHED_OFF));
        when(workspaces.holdActive(11)).thenReturn(true);
        when(work.asked(11, 42)).thenReturn(new OnWork.Asked(List.of(new OnWork.Request("asked:GITHUB:44", true)), 5L));

        assertThat(callbacks.invoke(SESSION, "asked", json.readTree("{}"))).isEqualTo(json.readTree("""
                        {"requests":[{"id":"asked:GITHUB:44","offered":true}],"read":5}
                        """));
        callbacks.invoke(SESSION, "answer", json.readTree("{\"id\":\"asked:GITHUB:44\",\"say\":true}"));

        verify(work).answer(11, 42, "asked:GITHUB:44", true);
    }

    @Test
    void shouldDecideNothingWhileTheWorkspaceIsNotActive() {
        assertThat(callbacks.invoke(SESSION, "asked", json.readTree("{}")))
                .isEqualTo(json.readTree("{\"requests\":[]}"));
        assertThatThrownBy(() ->
                        callbacks.invoke(SESSION, "answer", json.readTree("{\"id\":\"asked:GITHUB:44\",\"say\":true}")))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(work);
    }
}
