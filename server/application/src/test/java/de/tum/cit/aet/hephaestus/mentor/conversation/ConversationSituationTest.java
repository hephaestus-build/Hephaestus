package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

class ConversationSituationTest extends BaseUnitTest {

    /** The prompt is the home of the two questions: a changed sentence there must still reach the check. */
    @Test
    void shouldRecognizeEachClosingQuestionThatThePromptGives() throws IOException {
        String prompt =
                new ClassPathResource("agent/conversation/system.md").getContentAsString(StandardCharsets.UTF_8);
        String rule = prompt.substring(prompt.indexOf("3. Always end with this question"));

        assertThat(Pattern.compile("\"([^\"]+\\?)\"")
                        .matcher(rule.substring(0, rule.indexOf("\n\n")))
                        .results()
                        .map(question -> question.group(1)))
                .hasSize(2)
                .allSatisfy(question -> {
                    assertThat(ConversationSituation.asksForTheirWords(question))
                            .isTrue();
                    assertThat(ConversationSituation.asksForTheirWords(
                                    question.replace("write", "say").replace("schreiben", "sagen")))
                            .isTrue();
                });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Kai can't act on that yet: since when? How would you write that to Kai now?",
                "The reason is missing.\n\nHow would you say it to your team lead now?",
                "How would you write that to Dr. Miller now?",
                "How would you say that in the review now?",
                "Der Einstieg fehlt. Wie würdest du das Lukas jetzt schreiben?",
                "**Wie würdest du das jetzt sagen?**",
                "Der Einstieg fehlt. Wie würdest du das jetzt schreiben, Lukas?"
            })
    void shouldSeeThatAnAnswerAskedForTheNextTryWhenItEndsWithThatQuestion(String answer) {
        assertThat(ConversationSituation.asksForTheirWords(answer)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "That works: Kai knows what to do.",
                "How would you write that to Kai now? You can also stop here.",
                "What does the error say?",
                "How would you test that?",
                "How would you write that test?",
                "How would you write that in SQL?",
                "How would you write that for the empty list?",
                "Would you like to tell me what happened?",
                "Would you like me to write a short example?",
                "What would you tell my users?",
                "Was würdest du sagen, blockiert dich am meisten?",
                "Would you lock the row? What does the query write?",
                "Wie oft passiert das?"
            })
    void shouldNotTakeAnotherAnswerForARequestForTheNextTry(String answer) {
        assertThat(ConversationSituation.asksForTheirWords(answer)).isFalse();
    }
}
