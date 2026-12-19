package de.tum.cit.aet.hephaestus.reviews.practices.review.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.practices.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TrialReportTest extends BaseUnitTest {
    private final JsonMapper json = JsonMapper.builder().build();

    private static QuestionAnswer yes(String key) {
        return new QuestionAnswer(
                key,
                QuestionAnswer.Answer.YES,
                "The description names the goal.",
                null,
                List.of(new QuestionAnswer.Location("work/context/description.md", null, 1, 1)),
                false,
                null);
    }

    @Test
    void shouldReadAReportOfTheFirstVersionWithNoAnswers() {
        var report = json.readValue("{\"schemaVersion\":1,\"candidates\":[]}", TrialReport.class);

        assertThat(report.questions()).isNull();
        assertThat(report.answersOf(1, 2)).isEmpty();
    }

    @Test
    void shouldKeepTheAnswersOfTheLatestAttemptOfEachAssignment() {
        var report = TrialReport.empty()
                .with(new TrialReport.Answers(1, 2, List.of(yes("first"))))
                .with(new TrialReport.Answers(1, 3, List.of(yes("other-item"))))
                .with(new TrialReport.Answers(1, 2, List.of(yes("again"))));

        assertThat(report.answersOf(1, 2)).extracting(QuestionAnswer::key).containsExactly("again");
        assertThat(report.answersOf(1, 3)).extracting(QuestionAnswer::key).containsExactly("other-item");
        var read = json.readValue(json.writeValueAsString(report), TrialReport.class);
        assertThat(read).isEqualTo(report);
        assertThat(read.schemaVersion()).isEqualTo(TrialReport.VERSION);
    }

    @Test
    void shouldLeaveTheAnswersOutOfAReportWithout() {
        assertThat(json.valueToTree(TrialReport.empty()).has("questions")).isFalse();
    }

    @Test
    void shouldRefuseAnAnswerThatKeepsBothAnAnswerAndTheCheckThatStoppedIt() {
        assertThatThrownBy(() -> new QuestionAnswer(
                        "names-goal",
                        QuestionAnswer.Answer.NO,
                        "The description names no goal.",
                        "Name the goal.",
                        List.of(),
                        true,
                        QuestionAnswer.Check.EVIDENCE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new QuestionAnswer("names-goal", null, null, null, List.of(), false, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
