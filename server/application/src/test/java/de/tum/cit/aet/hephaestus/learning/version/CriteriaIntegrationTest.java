package de.tum.cit.aet.hephaestus.learning.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CriteriaIntegrationTest extends BaseIntegrationTest {
    private static final String FILE = """
        {"name":"Comments","reads":[],"criteria":[
          {"key":"clarity","question":"Is it clear?","expectation":"It is clear.","instructions":"Judge it.","subject":"comment",
           "responsible":{"scope":"SUBJECT","role":"author"},"basis":[{"kind":"PRACTICE","practice":"PRACTICE"}],
           "learning":["PRACTICE"],"form":"RUBRIC","options":[
             {"key":"unclear","label":"Unclear","description":"It is not.","example":"Fix this.","interpretation":"NOT_MET"},
             {"key":"clear","label":"Clear","description":"It is.","interpretation":"MET"}]}]}
        """;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private ReviewIntegrationData data;

    private long workspace;
    private long practice;
    private String file;

    @BeforeEach
    void practice() {
        var scenario = data.scenario();
        workspace = scenario.workspace().getId();
        practice = scenario.practice().getId();
        file = FILE.replace("PRACTICE\"", scenario.practice().getSlug() + "\"")
                .replace("\"kind\":\"" + scenario.practice().getSlug(), "\"kind\":\"PRACTICE");
    }

    private Criteria.Criterion publish(int version, String file) {
        return published.publish(workspace, "comments", version, file).criterion("clarity");
    }

    @Test
    void shouldKeepTheVersionOfAQuestionWhoseWordsStayTheSame() {
        var first = publish(1, file);
        assertThat(first.basis().path(0).path("kind").asString()).isEqualTo("PRACTICE");
        assertThat(first.practices()).containsExactly(practice);
        assertThat(publish(2, file).versionId()).isEqualTo(first.versionId());
    }

    @Test
    void shouldKeepTheAnswersComparableWhenOnlyTheWordsChange() {
        var first = publish(1, file);
        var next = publish(2, file.replace("Is it clear?", "Is the comment clear?"));
        assertThat(next.id()).isEqualTo(first.id());
        assertThat(next.versionId()).isNotEqualTo(first.versionId());
        var bar = publish(3, file.replace("\"NOT_MET\"", "\"PARTLY_MET\""));
        assertThat(bar.id()).isEqualTo(first.id());
        assertThat(bar.versionId()).isNotEqualTo(first.versionId());
    }

    @Test
    void shouldAskAnotherQuestionWhenItsPossibleAnswersOrItsPeopleChange() {
        var first = publish(1, file);
        var answers = publish(2, file.replace("\"key\":\"unclear\"", "\"key\":\"vague\""));
        assertThat(answers.id()).isNotEqualTo(first.id());
        var people = publish(3, file.replace("\"role\":\"author\"", "\"role\":\"resolver\""));
        assertThat(people.id()).isNotEqualTo(first.id()).isNotEqualTo(answers.id());
    }

    @Test
    void shouldGiveEachWorkflowItsOwnQuestion() {
        var other = published.publish(workspace, "other-comments", 1, file).criterion("clarity");
        assertThat(publish(1, file).id()).isNotEqualTo(other.id());
    }

    @Test
    void shouldRefuseAQuestionWithoutItsPracticeOrWithADocumentAsItsBasis() {
        assertThatExceptionOfType(InvalidInputException.class)
                .isThrownBy(() -> publish(1, file.replace("\"learning\":[\"", "\"learning\":[\"no-")))
                .withMessageContaining("Add the practice no-");
        assertThatExceptionOfType(InvalidInputException.class)
                .isThrownBy(() -> publish(1, file.replaceFirst("\\{\"kind\":\"PRACTICE\"[^}]*}", """
                        {"kind":"PASSAGE","item":"4","version":"v","quote":"Name what you want."}""")))
                .withMessageContaining("Name a practice");
    }
}
