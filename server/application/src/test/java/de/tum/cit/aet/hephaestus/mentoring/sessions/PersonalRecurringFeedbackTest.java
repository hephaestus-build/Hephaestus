package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Due;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Text;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Work;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The shape that {@code runtime/src/mentoring/sessions/session/java.ts} reads. */
class PersonalRecurringFeedbackTest extends BaseUnitTest {
    private static final UUID ID = UUID.fromString("26ca21eb-34b3-4668-9816-edc4de0b0dde");
    private final JsonMapper json = new JsonMapper();
    private final RecurringFeedbackTexts texts = mock(RecurringFeedbackTexts.class);
    private final PersonalRecurringFeedback feedback = new PersonalRecurringFeedback(texts);

    @Test
    void shouldGiveTheFirstThatIsDueOrNothing() {
        when(texts.due(4, 9)).thenReturn(List.of());
        assertThat(feedback.answer(4, 9, json.readTree("{}"))).isEqualTo(json.readTree("{}"));

        var work = List.of(
                new Work(12, "#12", Instant.EPOCH, "No reason", List.of("It gives no reason.")),
                new Work(11, null, Instant.EPOCH, "No reason", List.of()));
        when(texts.due(4, 9))
                .thenReturn(List.of(
                        new Due(ID, "Descriptions", "Does it give the reason?", work),
                        new Due(UUID.randomUUID(), "Tests", "Does a test fail?", work)));
        assertThat(feedback.answer(4, 9, json.readTree("{}"))).isEqualTo(json.readTree("""
                        {"due":{"id":"26ca21eb-34b3-4668-9816-edc4de0b0dde","name":"Descriptions",
                         "question":"Does it give the reason?","work":[
                          {"item":"12","at":"1970-01-01T00:00:00Z","answer":"No reason","name":"#12",
                           "statements":["It gives no reason."]},
                          {"item":"11","at":"1970-01-01T00:00:00Z","answer":"No reason","statements":[]}]}}
                        """));
    }

    @Test
    void shouldSaveATextOrSayWhyNot() {
        var text = new Text("Reason", "#12 gives none.", "Add it.");
        var request = json.readTree("""
                {"feedback":{"id":"26ca21eb-34b3-4668-9816-edc4de0b0dde","headline":"Reason","text":"#12 gives none.",
                 "nextStep":"Add it."},"looked":["12","code:5"]}
                """);
        when(texts.save(4, 9, ID, text, Set.of("12", "code:5"))).thenReturn(Optional.empty());
        assertThat(feedback.answer(4, 9, request)).isEqualTo(json.readTree("{\"saved\":true}"));
        ((ObjectNode) request).remove("looked");
        when(texts.save(4, 9, ID, text, null)).thenReturn(Optional.of("Write a shorter text."));
        assertThat(feedback.answer(4, 9, request))
                .isEqualTo(json.readTree("{\"refused\":\"Write a shorter text.\",\"saved\":false}"));
    }

    @Test
    void shouldRefuseATextThatMissesAPart() {
        for (var request : List.of(
                "{\"feedback\":{}}",
                "{\"feedback\":{\"id\":\"no id\",\"headline\":\"a\",\"text\":\"b\",\"nextStep\":\"c\"}}",
                "{\"feedback\":{\"id\":\"26ca21eb-34b3-4668-9816-edc4de0b0dde\",\"headline\":\"a\",\"text\":\" \"}}"))
            assertThatThrownBy(() -> feedback.answer(4, 9, json.readTree(request)))
                    .isInstanceOf(IllegalArgumentException.class);
    }
}
