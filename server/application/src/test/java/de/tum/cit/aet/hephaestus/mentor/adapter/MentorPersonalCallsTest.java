package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** A person's own question: the gateway's personal call with the review call's prompt, and its answer unchanged. */
@Tag("unit")
class MentorPersonalCallsTest {
    private static final Instant DEADLINE = Instant.parse("2026-12-06T10:10:00Z");
    private static final PersonalAttemptCredential CREDENTIAL = new PersonalAttemptCredential(
            7L,
            UUID.fromString("2d0b4f8e-5a3c-4f3b-9a51-0c7d6e9f1b22"),
            2L,
            UUID.randomUUID(),
            new PersonalRoute(7L, 21L, 22L, DataHandlingTier.CLOUD, 23L, 100_000, 4_000));
    private static final WorkPlaceCompositions.Prompt PROMPT = new WorkPlaceCompositions.Prompt(
            "You answer a question.",
            "The question.",
            "answer",
            "Answer the question.",
            "{\"type\":\"object\"}",
            "digest",
            "[]",
            null,
            List.of(),
            DEADLINE);

    private final RunModelCalls gateway = mock(RunModelCalls.class);
    private final MentorPersonalCalls calls = new MentorPersonalCalls(gateway);

    @ParameterizedTest
    @MethodSource("answers")
    void shouldAskThePersonalCallAndGiveTheAnswer(RunModelCalls.Answer answer, ReviewModelCalls.Answer expected) {
        when(gateway.askPersonal(new RunModelCalls.PersonalCall(
                        CREDENTIAL,
                        DEADLINE,
                        new RunModelCalls.Prompt(
                                "You answer a question.",
                                "The question.",
                                "answer",
                                "Answer the question.",
                                "{\"type\":\"object\"}"),
                        true)))
                .thenReturn(answer);

        assertThat(calls.ask(CREDENTIAL, DEADLINE, PROMPT, true)).isEqualTo(expected);
    }

    static Stream<Arguments> answers() {
        return Stream.of(
                Arguments.of(
                        new RunModelCalls.Answer.Called("{}", "personal-model"),
                        new ReviewModelCalls.Answer.Called("{}", "personal-model")),
                Arguments.of(new RunModelCalls.Answer.NoCall(), new ReviewModelCalls.Answer.NoCall()),
                Arguments.of(new RunModelCalls.Answer.Cut(), new ReviewModelCalls.Answer.Cut()),
                Arguments.of(
                        new RunModelCalls.Answer.Refused("CAPACITY", false),
                        new ReviewModelCalls.Answer.Refused("CAPACITY", false)),
                Arguments.of(
                        new RunModelCalls.Answer.Refused(RunModelCalls.PERSONAL_GRANT + "UNKNOWN_SPEND", true),
                        new ReviewModelCalls.Answer.Refused("PERSONAL_UNKNOWN_SPEND", true)));
    }
}
