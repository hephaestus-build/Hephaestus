package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
            assertIncomplete(evidence);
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

    @Test
    void shouldSaveDiskRecordsButOnlyTheProofOfTheCheckout(@TempDir Path root) throws IOException {
        var checkout = Files.createDirectory(root.resolve("checkout"));
        var code = Files.writeString(checkout.resolve("App.java"), "class App {}");
        var record = Files.writeString(root.resolve("core"), "original");
        var key = new CheckoutKey(1, "a".repeat(40), "b".repeat(40), null, null);
        var directory = new EvidenceDirectory("repos/reviewed/", checkout, key);
        try (var evidence = new PreparedEvidence(
                Map.of(),
                Map.of("context/core.json", record, "repos/reviewed/App.java", code),
                List.of(),
                manifest("COMPLETE"),
                List.of(directory))) {
            var frozen = files.freeze(snapshot, json.createObjectNode(), evidence);
            Files.writeString(record, "changed");
            var saved = files.verify(frozen.files(), frozen.digest());
            assertThat(saved.files()).containsOnlyKeys("context/core.json");
            assertThat(saved.files().get("context/core.json")).isEqualTo("original".getBytes(StandardCharsets.UTF_8));
            assertThat(saved.source().checkouts()).containsExactly(Map.entry(directory.target(), key));
            assertThat(saved.source().digests())
                    .containsExactlyEntriesOf(JobEvidenceFiles.checkoutDigests(List.of(directory)));
        }
    }

    @Test
    void shouldRefuseADirectoryWithoutARebuildKeyOrAReadableCheckout(@TempDir Path root) {
        var key = new CheckoutKey(1, "a".repeat(40), "b".repeat(40), null, null);
        for (var directory : List.of(
                new EvidenceDirectory("repos/reviewed/", root),
                new EvidenceDirectory("repos/reviewed/", root.resolve("missing"), key))) {
            try (var evidence =
                    new PreparedEvidence(Map.of(), Map.of(), List.of(), manifest("COMPLETE"), List.of(directory))) {
                assertIncomplete(evidence);
            }
        }
    }

    @Test
    void shouldRefuseOverlappingFilesAndReservedMetadata(@TempDir Path root) throws IOException {
        var disk = Files.writeString(root.resolve("core"), "other");
        try (var collision = new PreparedEvidence(
                        Map.of("context/core.json", new byte[1]),
                        Map.of("context/core.json", disk),
                        List.of(),
                        manifest("COMPLETE"));
                var reserved = new PreparedEvidence(
                        Map.of(AttemptInputs.CAPTURED_INPUTS, new byte[1]), manifest("COMPLETE"))) {
            assertIncomplete(collision);
            assertIncomplete(reserved);
        }
    }

    @Test
    void shouldCountDiskBytesAgainstTheSpaceLeftAfterMemoryFiles(@TempDir Path root) throws IOException {
        var disk = Files.write(root.resolve("core"), new byte[8192]);
        try (var evidence = new PreparedEvidence(
                Map.of("other", new byte[CaseFiles.LIMIT - 4096]),
                Map.of("context/core.json", disk),
                List.of(),
                manifest("COMPLETE"))) {
            assertThatThrownBy(() -> files.freeze(snapshot, json.createObjectNode(), evidence))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_TOO_LARGE));
        }
    }

    @Test
    void shouldRefuseALinkInPlaceOfACapturedFile(@TempDir Path root) throws IOException {
        var link = Files.createSymbolicLink(root.resolve("link"), Files.writeString(root.resolve("core"), "other"));
        try (var evidence =
                new PreparedEvidence(Map.of(), Map.of("context/core.json", link), List.of(), manifest("COMPLETE"))) {
            assertIncomplete(evidence);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"PARTIAL", "UNKNOWN"})
    void shouldRefuseUnexplainedGapsInTheWork(String completeness) {
        try (var evidence = new PreparedEvidence(Map.of(), manifest(completeness))) {
            assertIncomplete(evidence);
        }
    }

    @Test
    void shouldRefuseAnUnavailableSource() {
        var input = EvidenceSnapshotFixtures.snapshot(json);
        var source = EvidenceSnapshotFixtures.availableSource(input, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.unavailable(input, source);
        try (var evidence =
                new PreparedEvidence(Map.of(), json.treeToValue(input.path("manifest"), JobFolderIndex.class))) {
            assertIncomplete(evidence);
        }
    }

    @Test
    void shouldRequireUniquePathsAndServerMetadataEvenWithAMatchingInventoryDigest() {
        var bytes = new byte[] {1, 2, 3};
        var record =
                new AttemptInputs.RecordedFile("context/core.json", ProvenanceDigest.sha256Hex(bytes), "r--------");
        var entry = new CaseFiles.Entry(record, bytes);
        try (var evidence = new PreparedEvidence(Map.of(), manifest("COMPLETE"))) {
            var frozen = files.freeze(snapshot, json.createObjectNode(), evidence);
            var metadata = frozen.files().getFirst();
            assertThatThrownBy(() -> files.verify(List.of(entry), AttemptInputs.digest(List.of(record))))
                    .isInstanceOf(ItemCaptureException.class);
            var digest = AttemptInputs.digest(List.of(record, record, metadata.file()));
            assertThatThrownBy(() -> files.verify(List.of(entry, entry, metadata), digest))
                    .isInstanceOf(ItemCaptureException.class);
        }
    }

    private void assertIncomplete(PreparedEvidence evidence) {
        assertThatThrownBy(() -> files.freeze(snapshot, json.createObjectNode(), evidence))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.CAPTURE_FAILED));
    }
}
