package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ServedModelsTest {
    private final ServedModels served = new ServedModels();

    @Test
    void shouldReadAStreamedModelWhenItsEventArrivesInPieces() {
        var answer = served.answer(true);

        accept(answer, ": a comment\ndata: {\"mod");
        assertThat(served.names()).isEmpty();
        accept(answer, "el\":\"served-a\"}\r\n");

        assertThat(served.names())
                .as("the name is known before the stream ends")
                .containsExactly("served-a");
    }

    @Test
    void shouldReportEveryModelWhenTheAnswersNameDifferentOnes() {
        for (String name : new String[] {"served-b", "served-a", "served-b"}) {
            var answer = served.answer(false);
            accept(answer, "{\"model\":\"" + name + "\"}");
            answer.end();
        }

        assertThat(served.names()).containsExactly("served-a", "served-b");
    }

    @Test
    void shouldReportNoModelWhenACompleteAnswerNamesNone() {
        var named = served.answer(true);
        accept(named, "data: {\"model\":\"served-a\"}\n\ndata: [DONE]\n");
        named.end();
        var unnamed = served.answer(true);
        accept(unnamed, "data: not JSON\ndata: {\"model\":\" \"}\n");
        assertThat(served.names()).containsExactly("served-a");

        accept(unnamed, "data: [DONE]\n");

        assertThat(served.names()).isEmpty();
        served.clear();
        accept(served.answer(true), "data: {\"choices\":[]}\n");
        assertThat(served.names()).as("a cut answer is no answer").isEmpty();
    }

    private static void accept(ServedModels.Answer answer, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        answer.accept(bytes, bytes.length);
    }
}
