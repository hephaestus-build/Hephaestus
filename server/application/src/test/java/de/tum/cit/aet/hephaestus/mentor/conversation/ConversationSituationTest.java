package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConversationSituationTest extends BaseUnitTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Kai can't act on that yet: since when? How would you write that to Kai now?",
                "The reason is missing.\n\nHow would you say it to your team lead now?",
                "What would you tell Lukas first — where to start, or what is still rough?",
                "Der Einstieg fehlt. Wie würdest du das Lukas jetzt schreiben?",
                "**Wie würdest du das jetzt sagen?**"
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
                "Would you lock the row? What does the query write?",
                "Wie oft passiert das?"
            })
    void shouldNotTakeAnotherAnswerForARequestForTheNextTry(String answer) {
        assertThat(ConversationSituation.asksForTheirWords(answer)).isFalse();
    }
}
