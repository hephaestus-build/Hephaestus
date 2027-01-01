package de.tum.cit.aet.hephaestus.context.connections.integrations;

import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Progress and cooperative-cancellation port exposed to integration sync runners.
 *
 * <p><b>Runners must not throttle themselves.</b> Call {@link #progress} after every unit of vendor I/O
 * — every page, and at every phase boundary. The implementation owns the write budget and coalesces;
 * a runner that tries to be polite about it just starves the progress bar, which is the whole failure
 * this port exists to prevent.
 */
@NamedInterface(name = "integrations", propagate = false)
public interface SyncExecutionHandle {
    /**
     * A first read must not infer deletions from absence. Everything not yet fetched would look deleted.
     */
    boolean firstRead();

    /**
     * When the job started, also when another server started it. A source that was read after this time needs no second
     * read in the same job. Null when the caller does not know it.
     */
    default @Nullable Instant startedAt() {
        return null;
    }

    boolean isCancellationRequested();

    void reportCancelled();

    /**
     * Stands before work that a requested cancel skips. A requested cancel is recorded as observed here, and
     * the caller skips the work that follows. A cancel that arrives after the last checkpoint skipped nothing,
     * so it is never recorded and the finished run keeps its own outcome.
     *
     * @return whether the work after this checkpoint is skipped
     */
    default boolean stopsHere() {
        if (!isCancellationRequested()) {
            return false;
        }
        reportCancelled();
        return true;
    }

    void reportWarnings();

    /**
     * Retains the first incomplete operation for the terminal warning details. Later successful
     * progress must not replace that explanation. This is one observed warning, not a full history.
     */
    void reportWarnings(SyncProgress detail);

    /**
     * Reports progress. Both halves are required, and deliberately so.
     *
     * <p>{@link SyncProgress} is the only accepted detail shape rather than a free-form map: when each
     * integration wrote its own keys, the one key the UI renders ({@code currentStep}) had zero writers
     * and the keys that were written had zero readers. A typed parameter makes that class of mismatch a
     * compile error instead of a silent blank panel.
     *
     * @param itemsProcessed job-global processed count — the percent bar's numerator
     * @param itemsTotal     job-global total, or {@code null} when genuinely not yet knowable (renders
     *                       an indeterminate spinner — never fake a denominator to avoid it)
     * @param progressDetail the phase-local narrative; required, because a number with no words is
     *                       exactly the report that leaves an admin unable to tell a working sync from
     *                       a stuck one
     */
    void progress(@Nullable Integer itemsProcessed, @Nullable Integer itemsTotal, @NonNull SyncProgress progressDetail);
}
