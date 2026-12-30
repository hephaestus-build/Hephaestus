package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.spi.CapturedCheckouts;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The recorded files of a job's current copy, from which any server builds the folder of the job's attempt: the folder's
 * files in {@link ReviewAttemptInput} rows, and the checkouts that the rows leave out. Every read refuses a copy whose
 * rows are not the complete list that its receipt names.
 */
@Component
public class AttemptInputs {
    /** Where {@link CapturedInputs} is recorded with the files of a copy. No folder holds this path. */
    static final String CAPTURED_INPUTS = "copy/inputs.json";

    private static final JsonMapper JSON = new JsonMapper();

    /** How a folder stages a file that the server wrote itself. */
    private static final String OWNER_READS = "r--------";

    private final ReviewAttemptInputRepository rows;
    private final CapturedCheckouts checkouts;
    private final TransactionTemplate transactions;

    public AttemptInputs(
            ReviewAttemptInputRepository rows, CapturedCheckouts checkouts, PlatformTransactionManager transactions) {
        this.rows = rows;
        this.checkouts = checkouts;
        this.transactions = new TransactionTemplate(transactions);
    }

    /**
     * Records the files of a captured folder outside its checkouts, in the transaction that publishes the copy
     * ({@link de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures#finishCapture}).
     *
     * @return the digest of the complete list, for the receipt
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String record(
            long workspaceId, UUID jobId, UUID copyId, Map<String, Path> files, @Nullable CapturedInputs captured) {
        var recorded = new TreeMap<String, RecordedFile>();
        for (var file : files.entrySet()) {
            // One file in memory at a time: a folder can hold up to the workspace byte budget.
            byte[] content;
            String permissions;
            try {
                content = Files.readAllBytes(file.getValue());
                permissions = PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getValue()));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
            recorded.put(file.getKey(), record(workspaceId, jobId, copyId, file.getKey(), content, permissions));
        }
        if (captured != null)
            recorded.put(
                    CAPTURED_INPUTS,
                    record(workspaceId, jobId, copyId, CAPTURED_INPUTS, JSON.writeValueAsBytes(captured), OWNER_READS));
        return digest(recorded.values());
    }

    private RecordedFile record(
            long workspaceId, UUID jobId, UUID copyId, String path, byte[] content, String permissions) {
        var file = new RecordedFile(path, ProvenanceDigest.sha256Hex(content), permissions);
        if (rows.record(workspaceId, jobId, copyId, file, content) != 1)
            throw new IllegalStateException("A captured file was not recorded");
        return file;
    }

    /**
     * Replaces the files that were built for the copy's last attempt, in the transaction that gives the copy to the next
     * one. The captured files stay as they are.
     *
     * @return the contents that the receipt then names
     * @throws CheckoutUnverifiedException when a recorded file of the copy went since the attempt read it
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CopyContents replaceAttemptFiles(ReviewJob job, KeptCopy copy, Map<String, byte[]> files) {
        var stored = complete(job);
        // The next digest covers what is stored here, so a list that lost files would pass as complete from now on.
        if (!digest(stored).equals(copy.contents().digest()))
            throw new CheckoutUnverifiedException(
                    CheckoutUnverifiedException.Reason.MISMATCH, "The recorded files are no longer the kept copy");
        var recorded = new TreeMap<String, RecordedFile>();
        for (var file : stored)
            if (!copy.contents().attemptFiles().contains(file.path())) recorded.put(file.path(), file);
        if (!copy.contents().attemptFiles().isEmpty())
            rows.deleteFiles(
                    job.getWorkspaceId(),
                    job.getId(),
                    copy.id(),
                    copy.contents().attemptFiles());
        files.forEach((path, content) ->
                recorded.put(path, record(job.getWorkspaceId(), job.getId(), copy.id(), path, content, OWNER_READS)));
        return copy.contents().forAttempt(digest(recorded.values()), Set.copyOf(files.keySet()));
    }

    /** One recorded file: its path, content digest and POSIX permissions, including its executable mode. */
    public record RecordedFile(String path, String sha256, String permissions) {}

    /** The digest of a complete list: one line for each file, in the order of the paths. */
    static String digest(Collection<RecordedFile> files) {
        var list = new StringBuilder();
        files.stream()
                .sorted((left, right) -> left.path().compareTo(right.path()))
                .forEach(file -> list.append(file.path())
                        .append('\0')
                        .append(file.sha256())
                        .append('\0')
                        .append(file.permissions())
                        .append('\n'));
        return ProvenanceDigest.sha256Hex(list.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The files of the folder that the job's current copy holds; empty when the job has no copy, or no longer.
     *
     * @throws CheckoutUnverifiedException when the recorded files are not the complete list
     */
    public List<RecordedFile> list(ReviewJob job) {
        return complete(job).stream()
                .filter(file -> !file.path().equals(CAPTURED_INPUTS))
                .toList();
    }

    private List<RecordedFile> complete(ReviewJob job) {
        return verify(rows.findFiles(job.getWorkspaceId(), job.getId()));
    }

    private static List<RecordedFile> verify(List<ReviewAttemptInputRepository.File> stored) {
        if (stored.isEmpty()) return List.of();
        var files = stored.stream()
                .map(file -> new RecordedFile(file.getPath(), file.getSha256(), file.getPermissions()))
                .toList();
        if (!digest(files).equals(stored.getFirst().getListDigest()))
            throw new CheckoutUnverifiedException(
                    CheckoutUnverifiedException.Reason.MISMATCH, "The recorded files are not the complete copy");
        return files;
    }

    /**
     * What the job's current copy keeps beside its files; empty when it keeps none, as the copy of a composition.
     *
     * @throws CheckoutUnverifiedException when the recorded files are not the complete list, or this one changed
     */
    public Optional<CapturedInputs> captured(ReviewJob job) {
        return complete(job).stream()
                .filter(file -> file.path().equals(CAPTURED_INPUTS))
                .findFirst()
                .map(file -> JSON.readValue(
                        verifiedContent(job, file.path(), file.sha256(), Long.MAX_VALUE), CapturedInputs.class));
    }

    /** Skip a large change before fetching its bytes. The SQL bound still applies if the row changes after the list. */
    Optional<byte[]> retainedFile(ReviewJob job, String path, long maxBytes) {
        var stored = rows.findFiles(job.getWorkspaceId(), job.getId());
        verify(stored);
        return stored.stream()
                .filter(file -> file.getPath().equals(path) && file.getBytes() <= maxBytes)
                .findFirst()
                .map(file -> verifiedContent(job, path, file.getSha256(), maxBytes));
    }

    private byte[] verifiedContent(ReviewJob job, String path, String digest, long maxBytes) {
        byte[] content = content(job, path, maxBytes);
        if (!digest.equals(ProvenanceDigest.sha256Hex(content)))
            throw new CheckoutUnverifiedException(
                    CheckoutUnverifiedException.Reason.MISMATCH, "A recorded file differs from its digest");
        return content;
    }

    /**
     * The content of one recorded file, read alone so that a rebuild holds one file in memory at a time.
     *
     * @throws CheckoutUnverifiedException when the file was deleted since it was listed, as by an erasure
     */
    public byte[] content(ReviewJob job, String path) {
        return content(job, path, Long.MAX_VALUE);
    }

    private byte[] content(ReviewJob job, String path, long maxBytes) {
        byte[] content = rows.findContent(job.getWorkspaceId(), job.getId(), path, maxBytes);
        if (content == null)
            throw new CheckoutUnverifiedException(
                    CheckoutUnverifiedException.Reason.UNAVAILABLE, "A recorded file is unavailable");
        return content;
    }

    /**
     * Copies the recorded checkout to {@code target}.
     *
     * @throws CheckoutUnverifiedException when this server cannot build it
     */
    public void copyCheckout(long workspaceId, CheckoutKey key, Path target, Predicate<Path> verified) {
        checkouts.copy(workspaceId, key, target, verified);
    }

    /** Deletes the rows that no attempt can use; any server may run it. */
    public int removeEnded() {
        return Objects.requireNonNull(transactions.execute(status -> rows.deleteEnded()));
    }
}
