package de.tum.cit.aet.hephaestus.practices.version;

import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.definition;
import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.onPredecessorContract;
import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.rename;
import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.reviewedBy;
import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.withAbout;
import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.withCriteria;
import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.withLineNotes;
import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.withQuestions;
import static de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures.withReviewOn;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Two places decide what a change of a definition means: the review digest in the database, and the check for changed
 * criteria. This table says for each field which of the two must notice a change, so a new field needs a row.
 */
class PracticeDefinitionFieldsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private PracticeReviewDigest digest;

    /** One change of one field, and which of the two places must notice it. */
    private record Change(
            String field, PracticeDefinition before, PracticeDefinition after, boolean digest, boolean criteria) {}

    @Test
    void shouldNoticeAChangeOfEachFieldAsTheTableSays() {
        var base = definition();
        var reads = base.reads();
        var people = with(base, "reviewedBy", new ReviewedBy(ReviewedByKind.PEOPLE, limit("taste"), List.of()));
        var changes = List.of(
                new Change("name", base, rename(base, "Another name"), true, true),
                new Change(
                        "reviewOn",
                        base,
                        withReviewOn(
                                base, new ReviewOn(List.of(new ItemEventName("scm.pull_request.merged")), Map.of())),
                        false,
                        false),
                new Change(
                        "appliesWhen",
                        base,
                        with(
                                base,
                                "appliesWhen",
                                new AppliesWhen(
                                        List.of(new AppliesWhenClause(null, null, null, true)), "Not merged yet.")),
                        true,
                        true),
                new Change("about", base, withAbout(base, null), true, true),
                new Change("reads", base, onPredecessorContract(base), true, true),
                new Change("reviewedBy", base, reviewedBy(base, ReviewedByKind.NOBODY), true, false),
                new Change(
                        "reviewedBy",
                        people,
                        with(people, "reviewedBy", new ReviewedBy(ReviewedByKind.PEOPLE, limit("tone"), List.of())),
                        true,
                        false),
                new Change(
                        "reviewedBy",
                        base,
                        with(
                                base,
                                "reviewedBy",
                                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of(limit("tone")))),
                        true,
                        true),
                new Change("criteria", base, withCriteria(base, "Another criterion."), true, true),
                new Change("script", base, with(base, "script", "export default () => [];"), true, true),
                new Change(
                        "scan",
                        base,
                        with(
                                base,
                                "scan",
                                new ScanDefinition(
                                        new ItemKind("scm.file"), List.of("docs/**"), List.of(), List.of(), reads)),
                        true,
                        true),
                new Change("lineNotes", base, withLineNotes(base, false), false, false),
                new Change(
                        "guidance.whyItMatters",
                        base,
                        withGuidance(base, "whyItMatters", "Another reason."),
                        true,
                        true),
                new Change(
                        "guidance.whatGoodLooksLike",
                        base,
                        withGuidance(base, "whatGoodLooksLike", "Another one."),
                        false,
                        false),
                new Change("guidance.goingWell", base, withGuidance(base, "goingWell", "Another one."), false, false),
                new Change(
                        "guidance.visual",
                        base,
                        withGuidance(base, "visual", new PracticeVisual("<svg/>", "A")),
                        false,
                        false),
                new Change(
                        "guidance.guide",
                        base,
                        withGuidance(base, "guide", new PracticeGuide("Do it.", Map.of())),
                        false,
                        false),
                new Change(
                        "questions",
                        base,
                        withQuestions(base, List.of(new PracticeQuestion("purpose", "Is the purpose named?"))),
                        true,
                        true));

        assertThat(changes.stream().map(Change::field).distinct())
                .as("each field of a definition and of its guidance has a row")
                .containsExactlyInAnyOrderElementsOf(Stream.concat(
                                fieldsOf(PracticeDefinition.class).filter(field -> !field.equals("guidance")),
                                fieldsOf(PracticeGuidance.class).map(field -> "guidance." + field))
                        .toList());
        for (var change : changes) {
            assertThat(change.after()).as(change.field()).isNotEqualTo(change.before());
            assertThat(!digest.of(change.after()).equals(digest.of(change.before())))
                    .as("the review digest notices %s", change.after())
                    .isEqualTo(change.digest());
            assertThat(change.after().changesCriteriaOf(change.before()))
                    .as("the criteria check notices %s", change.after())
                    .isEqualTo(change.criteria());
        }
    }

    private static Stream<String> fieldsOf(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName);
    }

    private static ReviewLimit limit(String code) {
        return new ReviewLimit(code, "People judge this.");
    }

    private static PracticeDefinition with(PracticeDefinition original, String field, Object value) {
        var mapper = JsonMapper.builder().build();
        ObjectNode tree = mapper.valueToTree(original);
        tree.set(field, mapper.valueToTree(value));
        return mapper.treeToValue(tree, PracticeDefinition.class);
    }

    private static PracticeDefinition withGuidance(PracticeDefinition original, String field, Object value) {
        var mapper = JsonMapper.builder().build();
        ObjectNode guidance = mapper.valueToTree(original.guidance());
        guidance.set(field, mapper.valueToTree(value));
        return with(original, "guidance", mapper.treeToValue(guidance, PracticeGuidance.class));
    }
}
