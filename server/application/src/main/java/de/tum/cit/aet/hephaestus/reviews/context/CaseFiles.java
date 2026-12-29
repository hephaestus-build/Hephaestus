package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The same recorded files and checkout proofs as an attempt, before any practice or task is staged. */
@Component
@RequiredArgsConstructor
public class CaseFiles {
    static final int LIMIT = 16 * 1024 * 1024;
    private final JsonMapper json;
    private final CaseFileRepository store;

    /** Server-only metadata. It contains neither the practice nor its expected outcome. */
    public record Source(
            ItemSnapshot snapshot,
            JsonNode record,
            JobFolderIndex manifest,
            Map<String, CheckoutKey> checkouts,
            Map<String, String> digests) {}

    public record Frozen(String digest, List<Entry> files, List<String> limitations) {}

    /** A known boundary of what the source offers. Retryable failures and truncation cannot be saved. */
    private static final Set<String> LIMITATIONS = Set.of(
            SourceCaptureState.Available.LINKED_WORK_NOT_PROVEN_COMPLETE, SourceCaptureState.Available.WORDS_LEFT_OUT);

    @SuppressWarnings("ArrayRecordComponent") // The store writes these bytes once. Entries are never compared.
    public record Entry(AttemptInputs.RecordedFile file, byte[] bytes) {}

    public Frozen freeze(ItemSnapshot snapshot, JsonNode record, PreparedEvidence evidence) {
        var manifest = Objects.requireNonNull(evidence.manifest());
        if (!manifest.refusals().isEmpty()) throw incomplete();
        var limitations = new TreeSet<String>();
        for (var source : manifest.sources()) {
            if (!(source.state() instanceof SourceCaptureState.Available available)) throw incomplete();
            if (available.completeness() == SourceCompleteness.COMPLETE) continue;
            if (available.completeness() != SourceCompleteness.PARTIAL
                    || available.limitations().isEmpty()
                    || !LIMITATIONS.containsAll(available.limitations())) throw incomplete();
            limitations.addAll(available.limitations());
        }
        var checkouts = new TreeMap<String, CheckoutKey>();
        for (var directory : evidence.directories()) {
            var key = directory.checkout();
            if (key == null) throw incomplete();
            checkouts.put(directory.target(), key);
        }
        try {
            var digests = JobEvidenceFiles.checkoutDigests(evidence.directories());
            if (!digests.keySet().equals(checkouts.keySet())) throw incomplete();
            var metadata = json.writeValueAsBytes(new Source(snapshot, record, manifest, checkouts, digests));
            var files = new TreeMap<>(evidence.files());
            if (files.putIfAbsent(AttemptInputs.CAPTURED_INPUTS, metadata) != null) throw incomplete();
            // The checkout itself is not stored. Only its key and proof count towards the case limit.
            long size =
                    files.values().stream().mapToLong(content -> content.length).sum();
            if (size > LIMIT) throw tooLarge();
            for (var disk : evidence.filesOnDisk().entrySet()) {
                if (checkouts.keySet().stream().anyMatch(prefix -> disk.getKey().startsWith(prefix))) continue;
                var bytes = EvidenceFolders.readRegularFile(disk.getValue(), (int) (LIMIT - size) + 1)
                        .orElseThrow(CaseFiles::incomplete);
                size += bytes.length;
                if (size > LIMIT) throw tooLarge();
                if (files.putIfAbsent(disk.getKey(), bytes) != null) throw incomplete();
            }
            var entries = new ArrayList<Entry>();
            for (var file : files.entrySet()) {
                EvidenceFolders.safePath(Path.of("/case"), file.getKey());
                entries.add(new Entry(
                        new AttemptInputs.RecordedFile(
                                file.getKey(), ProvenanceDigest.sha256Hex(file.getValue()), "r--------"),
                        file.getValue()));
            }
            return new Frozen(
                    AttemptInputs.digest(entries.stream().map(Entry::file).toList()),
                    List.copyOf(entries),
                    List.copyOf(limitations));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public record Saved(Source source, Map<String, byte[]> files) {}

    /** Read the complete inventory under the account policy. Never publish the server metadata as a file. */
    public Saved read(long workspace, long account, UUID capture, String digest) {
        var entries = store.findFiles(workspace, account, capture).stream()
                .map(row -> new Entry(
                        new AttemptInputs.RecordedFile(row.getPath(), row.getSha256(), row.getPermissions()),
                        row.getContent()))
                .toList();
        return verify(entries, digest);
    }

    Saved verify(List<Entry> entries, String digest) {
        if (!AttemptInputs.digest(entries.stream().map(Entry::file).toList()).equals(digest)) throw incomplete();
        var staged = new TreeMap<String, byte[]>();
        for (var entry : entries) {
            var file = entry.file();
            if (!file.sha256().equals(ProvenanceDigest.sha256Hex(entry.bytes()))
                    || staged.putIfAbsent(file.path(), entry.bytes()) != null) throw incomplete();
        }
        var metadata = staged.remove(AttemptInputs.CAPTURED_INPUTS);
        if (metadata == null) throw incomplete();
        var source = json.readValue(metadata, Source.class);
        if (!source.checkouts().keySet().equals(source.digests().keySet())) throw incomplete();
        return new Saved(source, Map.copyOf(staged));
    }

    private static ItemCaptureException tooLarge() {
        return new ItemCaptureException(
                ItemCaptureCode.SOURCE_TOO_LARGE, "The work exceeds the 16 MiB limit for a saved case.");
    }

    public static ItemCaptureException incomplete() {
        return new ItemCaptureException(
                ItemCaptureCode.CAPTURE_FAILED, "Hephaestus could not save all the work for this test.");
    }

    public void store(long workspaceId, long accountId, UUID capture, Frozen frozen) {
        for (var entry : frozen.files()) {
            store.insert(workspaceId, accountId, capture, entry.file(), entry.bytes());
        }
    }
}
