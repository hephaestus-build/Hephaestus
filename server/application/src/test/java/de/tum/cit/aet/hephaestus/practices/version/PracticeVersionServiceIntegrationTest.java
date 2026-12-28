package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeVersionServiceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeReviewDigest digest;

    @Autowired
    JsonMapper mapper;

    private Practice create(String suffix) {
        var owner = persistUser("version-owner");
        var workspace = createWorkspace("version-" + suffix, "Versions", "version-org", AccountType.ORG, owner);
        return versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "owned-" + suffix,
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
    }

    @Test
    void shouldReadFileDigestsOnlyForAPackageInTheRequestedWorkspace(
            @Autowired WorkflowVersionService packages, @Autowired WorkflowVersionRepository rows) {
        var owner = persistUser("package-owner");
        var own = createWorkspace("package-own", "Own", "package-own-org", AccountType.ORG, owner);
        var other = createWorkspace("package-other", "Other", "package-other-org", AccountType.ORG, owner);
        var files = DefinitionTestFixtures.workflowFiles("Read once.", "scm.pull_request");
        long foreign = packages.save(other.getId(), "hand-off", files, null);
        assertThat(rows.fileDigests(other.getId(), new Long[] {foreign}))
                .extracting(WorkflowVersionRepository.FileDigest::getPath)
                .containsExactlyInAnyOrderElementsOf(files.keySet());
        assertThat(rows.fileDigests(own.getId(), new Long[] {foreign})).isEmpty();
    }

    @Test
    void shouldKeepPinnedHistoryButChangeTheDigestWhenOnlyTheNameChanges() {
        Practice practice = create("name");
        var first = practice.getCurrentVersion();
        var definition = versions.definitionOf(first);
        var second = versions.append(practice, DefinitionTestFixtures.rename(definition, "New display name"), null);
        assertThat(second.getNumber()).isEqualTo(2);
        assertThat(second.getName()).isEqualTo("New display name");
        assertThat(second.getReviewDigest()).isNotEqualTo(first.getReviewDigest());
        assertThat(second.getComparabilityClass()).isNotEqualTo(first.getComparabilityClass());
        assertThat(first.getMeaningKey()).isEqualTo(first.getId());
        assertThat(second.getMeaningKey()).isEqualTo(second.getId());
        assertThat(versions.definitionOf(first)).isEqualTo(definition);
        assertThat(presenter.viewCurrent(practice).changed()).containsExactly(PracticeDefinitionField.NAME);
        assertThat(presenter.viewCurrent(practice).reviewChanged()).isTrue();
        assertThat(presenter.history(practice))
                .extracting(version -> version.number())
                .containsExactly(2, 1);
    }

    @Test
    void shouldChangeTheDigestWhenCriteriaChange() {
        Practice practice = create("criteria");
        var first = practice.getCurrentVersion();
        var second = versions.append(
                practice, DefinitionTestFixtures.definition("Describe the change", "Different criteria."), null);
        assertThat(second.getReviewDigest()).startsWith("v7:").hasSize(67).isNotEqualTo(first.getReviewDigest());
        assertThat(presenter.viewCurrent(practice).changed()).containsExactly(PracticeDefinitionField.CRITERIA);
        assertThat(presenter.viewCurrent(practice).reviewChanged()).isTrue();
    }

    @Test
    void shouldKeepTheDigestAcrossOtherGuidanceEventAndDeliveryEdits() {
        var practice = create("presentation");
        var original = practice.getCurrentVersion();
        var definition = versions.definitionOf(original);
        var edited = new PracticeDefinition(
                definition.name(),
                new ReviewOn(List.of(), Map.of()),
                definition.appliesWhen(),
                definition.about(),
                definition.reads(),
                definition.reviewedBy(),
                definition.criteria(),
                definition.script(),
                definition.scan(),
                false,
                new PracticeGuidance(definition.guidance().whyItMatters(), "Updated guidance.", null, null, null),
                null);
        var appended = versions.append(practice, edited, null);
        assertThat(appended.getReviewDigest()).isEqualTo(original.getReviewDigest());
        assertThat(appended.getId()).isNotEqualTo(original.getId());
        assertThat(appended.getMeaningKey()).isEqualTo(original.getMeaningKey());
        assertThat(presenter.viewCurrent(practice).reviewChanged()).isFalse();
        assertThat(presenter.viewCurrent(practice).changed())
                .containsExactly(
                        PracticeDefinitionField.REVIEW_ON,
                        PracticeDefinitionField.LINE_NOTES,
                        PracticeDefinitionField.GUIDANCE);
    }

    @Test
    void shouldChangeTheDigestWhenOnlyTheReasonGivenToTheReviewerChanges() {
        var definition = (ObjectNode) mapper.valueToTree(DefinitionTestFixtures.definition());
        var original = digest.of(definition);
        var guidance = (ObjectNode) definition.get("guidance");
        guidance.put("whyItMatters", "It helps the next reader.");
        assertThat(digest.of(definition)).isNotEqualTo(original);
        guidance.putNull("whyItMatters");
        assertThat(digest.of(definition)).isNotEqualTo(original);
    }

    @Test
    void shouldStartANewDigestAndClassWhenAQuestionChanges() {
        var practice = create("questions");
        var without = practice.getCurrentVersion();
        var definition = versions.definitionOf(without);
        var names = new PracticeQuestion("names-change", "Does the description name the change?");
        var reason = new PracticeQuestion("gives-reason", "Does the description give the reason?");
        var reworded = new PracticeQuestion("names-change", "Does the title name the change?");

        var asked = Stream.of(List.of(names, reason), List.of(reason, names), List.of(names), List.of(reworded))
                .map(questions ->
                        versions.append(practice, DefinitionTestFixtures.withQuestions(definition, questions), null))
                .toList();
        var removed = versions.append(practice, definition, null);

        assertThat(without.getReviewDigest()).startsWith("v7:");
        assertThat(asked)
                .allSatisfy(version -> {
                    assertThat(version.getReviewDigest()).startsWith("v8:").hasSize(67);
                    assertThat(version.getComparabilityClass()).isEqualTo(version.getReviewDigest());
                })
                .extracting(PracticeVersion::getReviewDigest)
                .doesNotHaveDuplicates();
        assertThat(removed.getReviewDigest()).isEqualTo(without.getReviewDigest());
    }

    /** A question that was stored with space around it is read without it, so both forms are one standard. */
    @Test
    void shouldIgnoreTheSpaceAroundAStoredQuestion() {
        var definition = DefinitionTestFixtures.withQuestions(
                DefinitionTestFixtures.definition(),
                List.of(new PracticeQuestion("names-change", "Does the description name the change?")));
        ObjectNode stored = mapper.valueToTree(definition);
        var question = (ObjectNode) stored.path("questions").get(0);
        var clean = digest.of(definition);

        IntStream.rangeClosed(0, Character.MAX_VALUE)
                .filter(point -> Pattern.matches("[\\p{IsWhite_Space}\\x{FEFF}]", Character.toString(point)))
                .mapToObj(Character::toString)
                .forEach(space -> {
                    question.put("text", space + "Does the description name the change?" + space);
                    assertThat(digest.of(stored))
                            .as("U+%04X", space.codePointAt(0))
                            .isEqualTo(clean);
                });
        question.put("text", "Does the description  name the change?");
        assertThat(digest.of(stored)).isNotEqualTo(clean);
    }

    /** An empty list and null both mean no questions. */
    @Test
    void shouldKeepTheDigestOfADefinitionThatAsksNothing() {
        ObjectNode stored = mapper.valueToTree(DefinitionTestFixtures.definition());
        var original = digest.of(stored);
        stored.putArray("questions");
        assertThat(digest.of(stored)).isEqualTo(original);
        stored.putNull("questions");
        assertThat(digest.of(stored)).isEqualTo(original);
    }

    @Test
    void shouldDistinguishUnknownHistoricalAboutFromExplicitNobodyInTheDatabaseDigest() {
        var historical = (ObjectNode) mapper.valueToTree(DefinitionTestFixtures.definition());
        historical.remove("about");
        var nobody = historical.deepCopy();
        nobody.putNull("about");
        assertThat(digest.of(historical)).isNotEqualTo(digest.of(nobody));
        assertThat(historical.has("about")).isFalse();
    }
}
