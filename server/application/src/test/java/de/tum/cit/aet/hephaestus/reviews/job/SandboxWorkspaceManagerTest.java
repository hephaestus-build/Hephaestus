package de.tum.cit.aet.hephaestus.reviews.job;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class SandboxWorkspaceManagerTest {
    private SandboxWorkspaceManager manager;

    @TempDir
    Path temporary;

    @BeforeEach
    void setUp() {
        manager = new SandboxWorkspaceManager();
    }

    /** The archive shares the attempt's receipt and folder lease. */
    @Test
    void shouldStageTheArchiveInItsReceiptOwnedFolder() throws Exception {
        var archive = manager.createInputArchive(
                temporary.resolve("receipt-archives"), Map.of("inputs/a.txt", new byte[] {1}), Map.of());

        assertThat(archive.path()).isRegularFile().hasParent(temporary.resolve("receipt-archives"));
    }

    @Test
    void shouldPreserveMemoryAndDiskInputsInOneArchive() throws Exception {
        var source = Files.writeString(temporary.resolve("App.java"), "class App {}");
        var archive = manager.createInputArchive(
                temporary.resolve("receipt-archives"),
                Map.of("inputs/diff.patch", "diff".getBytes(UTF_8)),
                Map.of("inputs/repository/App.java", source));
        try {
            var captured = new HashMap<String, byte[]>();
            try (var tar = new TarArchiveInputStream(new GZIPInputStream(Files.newInputStream(archive.path())))) {
                TarArchiveEntry entry;
                while ((entry = tar.getNextEntry()) != null) {
                    if (!entry.isDirectory()) captured.put(entry.getName(), tar.readAllBytes());
                }
            }
            assertThat(captured).containsOnlyKeys("inputs/diff.patch", "inputs/repository/App.java");
            assertThat(captured.get("inputs/diff.patch")).isEqualTo("diff".getBytes(UTF_8));
            assertThat(captured.get("inputs/repository/App.java")).isEqualTo(Files.readAllBytes(source));
        } finally {
            Files.delete(archive.path());
        }
    }

    @Test
    void shouldKeepWritableRegionsWritableAndEvidenceReadOnly() throws Exception {
        var archive = manager.createInputArchive(
                temporary.resolve("receipt-archives"),
                Map.of(
                        "inputs/diff.patch",
                        new byte[0],
                        ".pi/settings.json",
                        new byte[0],
                        "out/.gitkeep",
                        new byte[0],
                        "work/analysis/.gitkeep",
                        new byte[0]),
                Map.of());
        try (var tar = new TarArchiveInputStream(new GZIPInputStream(Files.newInputStream(archive.path())))) {
            var modes = new HashMap<String, Integer>();
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) modes.put(entry.getName(), entry.getMode());
            assertThat(modes)
                    .containsEntry("inputs/", 0555)
                    .containsEntry("inputs/diff.patch", 0444)
                    .containsEntry(".pi/", 0755)
                    .containsEntry(".pi/settings.json", 0644)
                    .containsEntry("out/", 0755)
                    .containsEntry("out/.gitkeep", 0644)
                    .containsEntry("work/analysis/", 0755)
                    .containsEntry("work/analysis/.gitkeep", 0644);
        } finally {
            Files.delete(archive.path());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"../../etc/passwd", "/etc/shadow", ""})
    void shouldRejectUnsafeArchivePaths(String path) {
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"), Map.of(path, new byte[0]), Map.of()))
                .isInstanceOf(SandboxException.class);
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"), Map.of(), Map.of(path, temporary.resolve("file"))))
                .isInstanceOf(SandboxException.class);
    }

    @Test
    void shouldRejectSymbolicLinkDiskInputs() throws Exception {
        var source = Files.writeString(temporary.resolve("source"), "private");
        var link = Files.createSymbolicLink(temporary.resolve("link"), source);
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"), Map.of(), Map.of("input", link)))
                .isInstanceOf(SandboxException.class);
    }

    @Test
    void shouldStreamAnInputLargerThanTheFormerRepositoryBudget() throws Exception {
        var source = temporary.resolve("large.bin");
        byte[] chunk = new byte[1024 * 1024];
        Arrays.fill(chunk, (byte) 'x');
        try (var output = Files.newOutputStream(source)) {
            for (int index = 0; index < 64; index++) output.write(chunk);
        }
        var archive = manager.createInputArchive(
                temporary.resolve("receipt-archives"), Map.of(), Map.of("large.bin", source));
        try (var tar = new TarArchiveInputStream(new GZIPInputStream(Files.newInputStream(archive.path())))) {
            assertThat(tar.getNextEntry().getSize()).isEqualTo(64L * 1024 * 1024);
            assertThat(tar.transferTo(OutputStream.nullOutputStream())).isEqualTo(Files.size(source));
            assertThat(tar.getNextEntry()).isNull();
        } finally {
            Files.delete(archive.path());
        }
    }

    @Test
    void shouldStoreACompressibleRepositoryAtLessThanAQuarterOfItsTarSize() throws Exception {
        var source = Files.createDirectory(temporary.resolve("repository"));
        String content = "class Source {}\n".repeat(32 * 1024);
        for (int index = 0; index < 16; index++) {
            var directory = Files.createDirectory(source.resolve("package" + index));
            Files.writeString(directory.resolve("Source.java"), content);
        }
        var archive = manager.createInputArchive(
                temporary.resolve("receipt-archives"), Map.of(), Map.of(), Map.of("repos/reviewed/", source));
        try (var raw = new GZIPInputStream(Files.newInputStream(archive.path()))) {
            long tarBytes = raw.transferTo(OutputStream.nullOutputStream());
            assertThat(tarBytes).isEqualTo(archive.tarBytes()).isGreaterThan(8L * 1024 * 1024);
            assertThat(Files.size(archive.path())).isLessThan(tarBytes / 4);
        }
    }

    @Test
    void shouldProduceACompleteEmptyArchive() throws Exception {
        var archive = manager.createInputArchive(temporary.resolve("receipt-archives"), Map.of(), Map.of());
        try (var tar = new TarArchiveInputStream(new GZIPInputStream(Files.newInputStream(archive.path())))) {
            assertThat(tar.getNextEntry()).isNull();
            assertThat(archive.tarBytes()).isGreaterThanOrEqualTo(1024);
        } finally {
            Files.delete(archive.path());
        }
    }

    @Test
    void shouldStreamCapturedDirectoriesWithoutDuplicatingTheirManifestWitnesses() throws Exception {
        var source = Files.createDirectory(temporary.resolve("repository"));
        var git = Files.createDirectory(source.resolve(".git"));
        var head = Files.writeString(git.resolve("HEAD"), "captured-head");
        Files.writeString(source.resolve("App.java"), "source");
        var directories = Map.of("inputs/repository/", source);
        var archive = manager.createInputArchive(
                temporary.resolve("receipt-archives"),
                Map.of(),
                Map.of("inputs/repository/.git/HEAD", head),
                directories);
        try (var tar = new TarArchiveInputStream(new GZIPInputStream(Files.newInputStream(archive.path())))) {
            var names = new ArrayList<String>();
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) names.add(entry.getName());
            assertThat(names)
                    .doesNotHaveDuplicates()
                    .contains("inputs/repository/.git/HEAD", "inputs/repository/App.java");
        } finally {
            Files.delete(archive.path());
        }
    }

    @Test
    void shouldRejectDirectoryCollisionsAndMismatchedWitnesses() throws Exception {
        var source = Files.createDirectory(temporary.resolve("repository"));
        var other = Files.writeString(temporary.resolve("other"), "different");
        Files.writeString(source.resolve("file"), "captured");
        var directories = Map.of("repo/", source);
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"), Map.of("repo/file", new byte[0]), Map.of(), directories))
                .isInstanceOf(SandboxException.class);
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"), Map.of(), Map.of("repo/file", other), directories))
                .isInstanceOf(SandboxException.class);
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"),
                        Map.of(),
                        Map.of(),
                        Map.of("repo/", source, "repo/sub/", source)))
                .isInstanceOf(SandboxException.class);
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"), Map.of("repo", new byte[0]), Map.of(), directories))
                .isInstanceOf(SandboxException.class);
    }

    @Test
    void shouldRejectDuplicateDirectoryTargetsBeforeCreatingTheArchive() {
        var directory = new EvidenceDirectory("repo/", temporary);
        try (var inputs = new PreparedJobInputs(Map.of(), List.of(directory, directory), List.of(), null, null)) {
            assertThatThrownBy(inputs::directoryPaths).isInstanceOf(SandboxException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/repo/", "repo", "repo/../other/", "repo//", "repo/./", "repo\\sub/"})
    void shouldRejectInvalidDirectoryTargets(String target) {
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"), Map.of(), Map.of(), Map.of(target, temporary)))
                .isInstanceOf(SandboxException.class);
    }

    @Test
    void shouldRejectSymlinksAnywhereInACapturedDirectory() throws Exception {
        var source = Files.createDirectory(temporary.resolve("repository"));
        Files.createSymbolicLink(source.resolve("escape"), temporary);
        var directories = Map.of("repo/", source);
        assertThatThrownBy(() -> manager.createInputArchive(
                        temporary.resolve("receipt-archives"), Map.of(), Map.of(), directories))
                .isInstanceOf(SandboxException.class);
    }
}
