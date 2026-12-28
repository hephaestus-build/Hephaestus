package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CaseFilesTest extends BaseUnitTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final CaseFiles files = new CaseFiles(json, mock(CaseFileRepository.class));
    private final ItemSnapshot snapshot = new ItemSnapshot(
            new ItemRef(1, 2, new ItemKind("scm.pull_request"), 3L, null, null),
            new ItemVersion("1", null),
            null,
            Map.of(),
            List.of(),
            new ItemLabel(2, "Change", "Change", "Pull request", 1, null, null, null));

    private JobFolderIndex manifest(String completeness, String... limitations) {
        var input = EvidenceSnapshotFixtures.snapshot(json);
        var source = EvidenceSnapshotFixtures.availableSource(input, "scm.pull-request.core", null);
        source.withObject("state").put("completeness", completeness);
        for (String limitation : limitations)
            source.withObject("state").withArray("limitations").add(limitation);
        EvidenceSnapshotFixtures.file(input, source, "context/core.json", "b".repeat(64));
        return json.treeToValue(input.path("manifest"), JobFolderIndex.class);
    }

    @Test
    void shouldVerifyTheFileListAndEachByteBeforeStagingOnlyTheSavedWork() {
        var body = new byte[] {1, 2, 3};
        try (var evidence = new PreparedEvidence(Map.of("context/core.json", body), manifest("COMPLETE"))) {
            var frozen = files.freeze(snapshot, json.createObjectNode().put("title", "Saved"), evidence);
            var saved = files.verify(frozen.files(), frozen.digest());
            assertThat(saved.source().snapshot()).isEqualTo(snapshot);
            assertThat(saved.source().record().path("title").asString()).isEqualTo("Saved");
            assertThat(saved.files()).containsOnlyKeys("context/core.json");
            assertThat(saved.files().get("context/core.json")).containsExactly(1, 2, 3);
            assertThatThrownBy(() -> files.verify(frozen.files().subList(1, 2), frozen.digest()))
                    .isInstanceOf(ItemCaptureException.class);
            body[1] = 4;
            assertThatThrownBy(() -> files.verify(frozen.files(), frozen.digest()))
                    .isInstanceOf(ItemCaptureException.class);
        }
    }

    @Test
    void shouldCountAllFilesTowardsTheCaseLimit() {
        var half = new byte[CaseFiles.LIMIT / 2];
        try (var evidence = new PreparedEvidence(Map.of("a", half, "b", half), manifest("COMPLETE"))) {
            assertThatThrownBy(() -> files.freeze(snapshot, json.createObjectNode(), evidence))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_TOO_LARGE));
        }
    }

    @Test
    void shouldRefuseAnInterruptedCapture() {
        try (var evidence = new PreparedEvidence(Map.of(), manifest("PARTIAL", "DISCUSSION_NOT_READ_WHOLE"))) {
            assertThatThrownBy(() -> files.freeze(snapshot, json.createObjectNode(), evidence))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.CAPTURE_FAILED));
        }
    }

    @Test
    void shouldRetainKnownLimitsOfTheCapturedWork() {
        var limit = "LINKED_WORK_NOT_PROVEN_COMPLETE";
        try (var evidence = new PreparedEvidence(Map.of(), manifest("PARTIAL", limit))) {
            assertThat(files.freeze(snapshot, json.createObjectNode(), evidence).limitations())
                    .containsExactly(limit);
        }
    }
}
