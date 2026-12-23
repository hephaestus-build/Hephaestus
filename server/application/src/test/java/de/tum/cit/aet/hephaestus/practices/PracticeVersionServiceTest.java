package de.tum.cit.aet.hephaestus.practices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.curated.PracticeIdentities;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.util.List;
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
    private final SourceContractPins pins = mock(
            SourceContractPins.class,
            call -> call.getMethod().getName().equals("forEdit") ? call.getArgument(1) : null);
    private final PracticeReviewDigest digests = mock(PracticeReviewDigest.class);
    private final PracticeVersionService service = new PracticeVersionService(
            mock(PracticeRepository.class),
            versions,
            MAPPER,
            pins,
            mock(PracticeDrafts.class),
            mock(PracticeIdentities.class),
            digests);

    @ParameterizedTest
    @MethodSource("incompleteDefinitions")
    void shouldOmitAnIncompleteHistoricalDefinitionWithoutChangingRecordedFacts(ObjectNode recorded) {
        String original = recorded.toString();
        var version = TestEntities.practiceVersion(9_007_199_254_740_993L, 3, recorded, "v6:" + "a".repeat(64));
        var view = service.view(version, null, null);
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
        assertThat(service.view(version, null, null).definition()).isEqualTo(service.definitionOf(version));
        assertThat(service.definitionOf(version).about()).isNull();
    }

    @Test
    void shouldNameTheCommitAVersionWasReadAtAndNoneForAVersionMadeInHephaestus() {
        var fromRepository = TestEntities.practiceVersion(2L, 2, definition(), "v6:" + "c".repeat(64));
        ReflectionTestUtils.setField(fromRepository, "sourceCommit", "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39");
        var madeHere = TestEntities.practiceVersion(3L, 3, definition(), "v6:" + "d".repeat(64));

        assertThat(service.view(fromRepository, null, null).sourceCommit())
                .isEqualTo("4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39");
        assertThat(service.view(madeHere, null, null).sourceCommit()).isNull();
    }

    @Test
    void shouldNameEveryVersionThatRunsTheReviewOfTheCurrentOneUnderAnyAcceptedPin() {
        var current = DefinitionTestFixtures.definition();
        var predecessor = DefinitionTestFixtures.onPredecessorContract(current);
        var version = mock(PracticeVersion.class);
        when(version.getWorkspaceId()).thenReturn(7L);
        when(version.getDefinition()).thenReturn(definition());
        var practice = mock(Practice.class);
        when(practice.getId()).thenReturn(5L);
        when(practice.getCurrentVersion()).thenReturn(version);
        doReturn(List.of(predecessor, current)).when(pins).acceptedForms(any());
        when(digests.of(current)).thenReturn("v6:current");
        when(digests.of(predecessor)).thenReturn("v6:predecessor");
        when(versions.findReviewDigests(7L, List.of(5L)))
                .thenReturn(List.of(
                        new PracticeVersionRepository.ReviewDigestRow(1, 5, "v6:current"),
                        new PracticeVersionRepository.ReviewDigestRow(2, 5, "v6:other"),
                        new PracticeVersionRepository.ReviewDigestRow(3, 5, "v6:predecessor"),
                        new PracticeVersionRepository.ReviewDigestRow(4, 5, null)));

        assertThat(service.withTheReviewOf(practice)).containsExactlyInAnyOrder(1L, 3L);
    }

    private static Stream<ObjectNode> incompleteDefinitions() {
        var missingAbout = definition();
        missingAbout.remove("about");
        var missingSourceContract = definition();
        ((ObjectNode) missingSourceContract.path("reads")).putNull("contract");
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
        return Stream.of(missingAbout, missingSourceContract, missingScanReads, missingLimitCode);
    }

    private static ObjectNode definition() {
        return (ObjectNode) MAPPER.valueToTree(DefinitionTestFixtures.definition());
    }
}
