package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeVersionServiceTest extends BaseUnitTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private final PracticeVersionRepository versions = mock(PracticeVersionRepository.class);
    private final PracticeVersionService service = new PracticeVersionService(
            mock(PracticeRepository.class),
            versions,
            MAPPER,
            mock(PracticeDefinitionValidator.class),
            mock(StoredWorkflows.class),
            mock(PracticeFiles.class));

    @ParameterizedTest
    @MethodSource("incompleteDefinitions")
    void shouldOmitAnIncompleteHistoricalDefinitionWithoutChangingRecordedFacts(ObjectNode recorded) {
        String original = recorded.toString();
        var version = TestEntities.practiceVersion(9_007_199_254_740_993L, 3, recorded, "v6:" + "a".repeat(64));
        var view = service.view(version, null, null, null);
        assertThat(view.id()).isEqualTo("9007199254740993");
        assertThat(view.definition()).isNull();
        assertThat(version.getDefinition().toString()).isEqualTo(original);
        assertThat(recorded.toString()).isEqualTo(original);
    }

    @Test
    void shouldExposeACompleteDefinitionWithAnExplicitNullAbout() {
        var recorded = definition();
        recorded.putNull("about");
        var version = TestEntities.practiceVersion(1L, 1, recorded, "v6:" + "b".repeat(64));
        assertThat(service.view(version, null, null, null).definition()).isEqualTo(service.definitionOf(version));
        assertThat(service.definitionOf(version).about()).isNull();
    }

    @Test
    void shouldNameTheCommitAVersionWasReadAtAndNoneForAVersionMadeInHephaestus() {
        var fromRepository = TestEntities.practiceVersion(2L, 2, definition(), "v6:" + "c".repeat(64));
        ReflectionTestUtils.setField(fromRepository, "sourceCommit", "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39");
        var madeHere = TestEntities.practiceVersion(3L, 3, definition(), "v6:" + "d".repeat(64));

        assertThat(service.view(fromRepository, null, null, null).sourceCommit())
                .isEqualTo("4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39");
        assertThat(service.view(madeHere, null, null, null).sourceCommit()).isNull();
    }

    @Test
    void shouldShowBothVersionsAndKeepTheirSeparateMeaningsWhenTheDefinitionsNowMatch() {
        var digest = "v7:" + "b".repeat(64);
        var earlier = TestEntities.practiceVersion(978863L, 2, definition(), digest);
        var current = TestEntities.practiceVersion(978864L, 3, definition(), digest);
        var previous = new PracticeVersionRepository.PreviousDefinition(
                978864L, earlier.getDefinition(), earlier.getMeaningKey());
        var first = service.view(earlier, null, null, null);
        var second = service.view(current, previous, null, null);

        assertThat(first.number()).isEqualTo(2);
        assertThat(second.number()).isEqualTo(3);
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(second.definition()).isNotNull().isEqualTo(first.definition());
        assertThat(second.reviewDigest()).isEqualTo(first.reviewDigest());
        assertThat(second.changed()).isEmpty();
        assertThat(second.reviewChanged()).isTrue();
    }

    @Test
    void shouldNameForEachVersionTheVersionsOfItsPracticeWithTheSameQuestionAndWorkflow() {
        var current = DefinitionTestFixtures.definition();
        var changed = DefinitionTestFixtures.withCriteria(current, "Name the risk.");
        when(versions.findQuestions(7L, Set.of(1L, 2L, 4L, 9L)))
                .thenReturn(List.of(
                        new PracticeVersionRepository.Question(
                                1, 5, MAPPER.valueToTree(current), "v7:current", null, null),
                        new PracticeVersionRepository.Question(
                                2, 5, MAPPER.valueToTree(changed), "v7:changed", null, null),
                        new PracticeVersionRepository.Question(
                                4, 5, MAPPER.valueToTree(changed), "v7:changed", 1L, "other")));
        when(versions.findReviewDigests(7L, Set.of(5L)))
                .thenReturn(List.of(
                        new PracticeVersionRepository.ReviewDigestRow(1, 5, "v7:current", null, null),
                        new PracticeVersionRepository.ReviewDigestRow(2, 5, "v7:changed", null, null),
                        new PracticeVersionRepository.ReviewDigestRow(3, 5, "v7:current", null, null),
                        new PracticeVersionRepository.ReviewDigestRow(4, 5, "v7:changed", 1L, "other")));

        assertThat(service.sameQuestion(7L, Set.of(1L, 2L, 4L, 9L)))
                .containsOnly(Map.entry(1L, Set.of(1L, 3L)), Map.entry(2L, Set.of(2L)), Map.entry(4L, Set.of(4L)));
    }

    @Test
    void shouldNotTakeAnotherPracticeWithTheSameDefinitionForTheSameQuestion() {
        var definition = DefinitionTestFixtures.definition();
        when(versions.findQuestions(7L, Set.of(1L, 11L)))
                .thenReturn(List.of(
                        new PracticeVersionRepository.Question(
                                1, 5, MAPPER.valueToTree(definition), "v7:same", null, null),
                        new PracticeVersionRepository.Question(
                                11, 6, MAPPER.valueToTree(definition), "v7:same", null, null)));
        when(versions.findReviewDigests(7L, Set.of(5L, 6L)))
                .thenReturn(List.of(
                        new PracticeVersionRepository.ReviewDigestRow(1, 5, "v7:same", null, null),
                        new PracticeVersionRepository.ReviewDigestRow(11, 6, "v7:same", null, null)));

        assertThat(service.sameQuestion(7L, Set.of(1L, 11L)))
                .containsOnly(Map.entry(1L, Set.of(1L)), Map.entry(11L, Set.of(11L)));
    }

    @ParameterizedTest
    @MethodSource("incompleteDefinitions")
    void shouldTakeAVersionThatThisReleaseCannotReadForItsOwnQuestionOnly(ObjectNode recorded) {
        var current = DefinitionTestFixtures.definition();
        when(versions.findQuestions(7L, Set.of(1L, 2L)))
                .thenReturn(List.of(
                        new PracticeVersionRepository.Question(1, 5, recorded, "v7:old", null, null),
                        new PracticeVersionRepository.Question(
                                2, 5, MAPPER.valueToTree(current), "v7:current", null, null)));
        when(versions.findReviewDigests(7L, Set.of(5L)))
                .thenReturn(List.of(
                        new PracticeVersionRepository.ReviewDigestRow(1, 5, "v7:old", null, null),
                        new PracticeVersionRepository.ReviewDigestRow(2, 5, "v7:current", null, null),
                        new PracticeVersionRepository.ReviewDigestRow(3, 5, "v7:old", null, null)));

        assertThat(service.sameQuestion(7L, Set.of(1L, 2L)))
                .containsOnly(Map.entry(1L, Set.of(1L)), Map.entry(2L, Set.of(2L)));
    }

    private static Stream<ObjectNode> incompleteDefinitions() {
        var missingName = definition();
        missingName.remove("name");
        var missingReviewer = definition();
        ((ObjectNode) missingReviewer.path("reviewedBy")).remove("by");
        var missingAbout = definition();
        missingAbout.remove("about");
        var missingSources = definition();
        ((ObjectNode) missingSources.path("reads")).remove("sources");
        var missingScanReads = definition();
        var scan = missingScanReads.putObject("scan");
        scan.put("itemKind", "scm.file");
        scan.putArray("include").add("**/*.ts");
        scan.putArray("exclude");
        scan.putArray("context").add("**/*");
        var missingLimitCode = definition();
        ((ObjectNode) missingLimitCode.path("reviewedBy"))
                .putArray("limits")
                .addObject()
                .put("description", "A previously recorded limitation.");
        return Stream.of(
                missingName, missingReviewer, missingAbout, missingSources, missingScanReads, missingLimitCode);
    }

    private static ObjectNode definition() {
        return (ObjectNode) MAPPER.valueToTree(DefinitionTestFixtures.definition());
    }
}
