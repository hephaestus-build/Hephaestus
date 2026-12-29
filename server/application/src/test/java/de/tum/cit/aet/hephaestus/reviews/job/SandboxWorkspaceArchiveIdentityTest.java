package de.tum.cit.aet.hephaestus.reviews.job;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Any server replica builds a sandbox's input archive from the same inputs, so two builds of the same inputs are byte
 * for byte the same, whenever and wherever they run.
 */
@Tag("unit")
class SandboxWorkspaceArchiveIdentityTest {

    @TempDir
    Path temporary;

    @Test
    void shouldWriteTheSameBytesForTheSameInputsOnAnotherReplica() throws Exception {
        // Replica A: the inputs in one order, its checkout files written first, at one time.
        Path checkoutA = checkout(temporary.resolve("a"), List.of("src/B.java", "src/A.java", "README.md"), 1_000);
        var foldersA = new LinkedHashMap<String, Path>();
        foldersA.put("repos/reviewed/", checkoutA);
        foldersA.put("repos/base/", checkout(temporary.resolve("base-a"), List.of("BASE.md"), 1_000));
        var archiveA = new SandboxWorkspaceManager()
                .createInputArchive(
                        temporary.resolve("spool-a"), ordered("inputs/z.json", "inputs/a.json"), Map.of(), foldersA);
        // Replica B: the same inputs in the other order, its checkout written in another order and at another time.
        Path checkoutB = checkout(temporary.resolve("b"), List.of("README.md", "src/A.java", "src/B.java"), 9_000);
        var foldersB = new LinkedHashMap<String, Path>();
        foldersB.put("repos/base/", checkout(temporary.resolve("base-b"), List.of("BASE.md"), 9_000));
        foldersB.put("repos/reviewed/", checkoutB);
        var archiveB = new SandboxWorkspaceManager()
                .createInputArchive(
                        temporary.resolve("spool-b"), ordered("inputs/a.json", "inputs/z.json"), Map.of(), foldersB);

        byte[] bytesA = Files.readAllBytes(archiveA.path());
        byte[] bytesB = Files.readAllBytes(archiveB.path());
        assertThat(bytesB).isEqualTo(bytesA);
        var sha256 = MessageDigest.getInstance("SHA-256");
        assertThat(sha256.digest(bytesB)).isEqualTo(sha256.digest(bytesA));
        assertThat(Arrays.copyOfRange(bytesA, 4, 10))
                .containsExactly((byte) 0, (byte) 0, (byte) 0, (byte) 0, (byte) 4, (byte) 0xff);
    }

    @Test
    void shouldRecordNoTimeHostUserOrOrderOfItsOwn() throws Exception {
        Path checkout = checkout(temporary.resolve("c"), List.of("src/B.java", "src/A.java"), 5_000);
        var archive = new SandboxWorkspaceManager()
                .createInputArchive(
                        temporary.resolve("spool"),
                        ordered("inputs/z.json", "inputs/a.json"),
                        Map.of(),
                        Map.of("repos/reviewed/", checkout));

        List<String> names = new ArrayList<>();
        try (var tar = new TarArchiveInputStream(new GZIPInputStream(Files.newInputStream(archive.path())))) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                names.add(entry.getName());
                assertThat(entry.getModTime().toInstant()).as(entry.getName()).isEqualTo(Instant.EPOCH);
                assertThat(entry.getUserName()).as(entry.getName()).isEmpty();
                assertThat(entry.getGroupName()).as(entry.getName()).isEmpty();
            }
        }
        assertThat(names).isSorted();
    }

    private static Map<String, byte[]> ordered(String... paths) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (String path : paths) files.put(path, path.getBytes(UTF_8));
        return files;
    }

    /** A checkout folder with these files, written in this order, each with this modification time. */
    private static Path checkout(Path root, List<String> files, long modifiedMillis) throws Exception {
        for (String file : files) {
            Path path = root.resolve(file);
            Files.createDirectories(path.getParent());
            Files.writeString(path, file);
            Files.setLastModifiedTime(path, FileTime.fromMillis(modifiedMillis));
        }
        return root;
    }
}
