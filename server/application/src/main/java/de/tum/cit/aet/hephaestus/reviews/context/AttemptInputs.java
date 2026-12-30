package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.spi.CapturedCheckouts;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Objects;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The recorded files of a job's copy, in {@link ReviewAttemptInput} rows, and the checkouts that the rows leave out.
 */
@Component
public class AttemptInputs {
    /** Where a saved case keeps its source record beside its files. No folder holds this path. */
    static final String CAPTURED_INPUTS = "copy/inputs.json";

    private final ReviewAttemptInputRepository rows;
    private final CapturedCheckouts checkouts;
    private final TransactionTemplate transactions;

    public AttemptInputs(
            ReviewAttemptInputRepository rows, CapturedCheckouts checkouts, PlatformTransactionManager transactions) {
        this.rows = rows;
        this.checkouts = checkouts;
        this.transactions = new TransactionTemplate(transactions);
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
