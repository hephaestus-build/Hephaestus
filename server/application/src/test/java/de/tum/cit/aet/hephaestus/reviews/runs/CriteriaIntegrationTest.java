package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository;
import de.tum.cit.aet.hephaestus.learning.version.Criteria;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.workflows.contract.AnswerForm;
import de.tum.cit.aet.hephaestus.reviews.workflows.contract.CriterionVersions;
import de.tum.cit.aet.hephaestus.reviews.workflows.contract.CriterionVersions.Option;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@OwnerScope.StoredOwnerOperation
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
    private long entry;
    private String file;

    @BeforeEach
    void practice() {
        var scenario = data.scenario();
        workspace = scenario.workspace().getId();
        practice = scenario.practice().getId();
        entry = published.practice(workspace, scenario.practice().getSlug(), "Say what you mean.");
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
        assertThat(first.basis().path(0).path("text").asString()).isEqualTo("Say what you mean.");
        assertThat(first.practices()).containsExactly(practice);
        assertThat(publish(2, file).versionId()).isEqualTo(first.versionId());
    }

    @Test
    void shouldKeepTheWordsThatHelpedWithAnEarlierAnswerWhenThePracticeChanges(
            @Autowired JdbcClient jdbc, @Autowired OwnerScope owners, @Autowired TransactionTemplate transactions) {
        published.practice(workspace, "helps", "As it was.");
        var helped = file.replaceFirst("\"learning\":\\[\"[^\"]+\"]", "\"learning\":[\"helps\"]");
        var first = publish(1, helped);
        published.practice(workspace, "helps", "As it is now.");
        var next = publish(2, helped);
        assertThat(next.id()).isEqualTo(first.id());
        var words = transactions.execute(_ -> {
            owners.ofWorkspaceJob(workspace);
            return jdbc.sql("""
                SELECT v.summary FROM reviews.criterion_learning l
                JOIN learning_entry_version v ON v.id=l.learning_entry_version_id
                WHERE l.criterion_version_id IN (:versions) ORDER BY l.criterion_version_id
                """)
                    .param("versions", List.of(first.versionId(), next.versionId()))
                    .query(String.class)
                    .list();
        });
        assertThat(words).containsExactly("As it was.", "As it is now.");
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
    void shouldGiveEachVersionOfAQuestionInItsOwnWords(
            @Autowired CriterionVersions versions,
            @Autowired OwnerScope owners,
            @Autowired TransactionTemplate transactions) {
        var old = published.publish(workspace, "comments", 1, file);
        long first = old.criterion("clarity").versionId();
        long next = publish(2, file.replace("Is it clear?", "Is the comment clear?"))
                .versionId();
        long elsewhere = data.scenario().workspace().getId();
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(workspace);
            var words = versions.byId(workspace, Set.of(first, next));
            assertThat(words).containsOnlyKeys(first, next);
            assertThat(versions.ofWorkflow(workspace, old.version()))
                    .containsExactly(words.get(first))
                    .singleElement()
                    .satisfies(one -> {
                        assertThat(one.question()).isEqualTo("Is it clear?");
                        assertThat(one.key()).isEqualTo("clarity");
                        assertThat(one.number()).isEqualTo(1);
                        assertThat(one.form()).isEqualTo(AnswerForm.RUBRIC);
                        assertThat(one.options())
                                .containsExactly(
                                        new Option("unclear", "Unclear", "It is not.", "NOT_MET"),
                                        new Option("clear", "Clear", "It is.", "MET"));
                        assertThat(one.basisVersionIds()).hasSize(1);
                        assertThat(one.current()).isFalse();
                    });
            assertThat(words).hasEntrySatisfying(next, one -> {
                assertThat(one.question()).isEqualTo("Is the comment clear?");
                assertThat(one.current()).isTrue();
            });
            assertThat(versions.byId(elsewhere, Set.of(first))).isEmpty();
        });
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
    void shouldKeepAnArchivedPracticeOnlyInAQuestionThatAlreadyNamesIt(
            @Autowired LearningEntryRepository entries,
            @Autowired OwnerScope owners,
            @Autowired TransactionTemplate transactions) {
        var first = publish(1, file);
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(workspace);
            entries.setState(workspace, entry, LearningState.ARCHIVED);
        });
        assertThat(publish(2, file).versionId()).isEqualTo(first.versionId());
        assertThatExceptionOfType(InvalidInputException.class)
                .isThrownBy(() -> publish(3, file.replace("\"key\":\"clarity\"", "\"key\":\"tone\"")))
                .withMessageContaining("is archived");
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
                .withMessageContaining("no published Learning entry no-");
        published.competency(workspace, "a-skill");
        assertThatExceptionOfType(InvalidInputException.class)
                .isThrownBy(() -> publish(1, file.replaceFirst("\"practice\":\"[^\"]+", "\"practice\":\"a-skill")))
                .withMessage("a-skill is not a practice.");
        assertThatExceptionOfType(InvalidInputException.class)
                .isThrownBy(() -> publish(1, file.replaceFirst("\\{\"kind\":\"PRACTICE\"[^}]*}", """
                        {"kind":"PASSAGE","item":"4","version":"v","quote":"Name what you want."}""")))
                .withMessageContaining("Name a practice");
    }
}
