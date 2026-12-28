package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Shares one fetch and its availability fact across the sources in this capture. */
public final class ScmCapturePreparation {
    private final ReentrantLock lock = new ReentrantLock();
    private boolean fetched;
    private @Nullable ScmDiffVersion diffVersion;

    private ReviewRepositoryPreparer.@Nullable PreparedReview prepared;
    private @Nullable RuntimeException failure;
    private @Nullable SourceAbsenceReason unavailable;

    /** Read version metadata only after a successful clone fetch and before the snapshot transaction. */
    public void fetchDiffVersion(Supplier<ScmDiffVersion> read) {
        lock.lock();
        try {
            if (!fetched) throw new IllegalStateException("The diff version follows the repository fetch");
            if (failure == null && unavailable == null) diffVersion = read.get();
        } finally {
            lock.unlock();
        }
    }

    @Nullable
    ScmDiffVersion diffVersion() {
        lock.lock();
        try {
            return diffVersion;
        } finally {
            lock.unlock();
        }
    }

    /**
     * A preparation that reads the mirror as it is, with no fetch. Commits are content-addressed, so a range that the
     * mirror holds reads as a fetch would read it; a missing commit makes the clone unavailable.
     */
    public static ScmCapturePreparation fromMirror() {
        var preparation = new ScmCapturePreparation();
        preparation.fetched = true;
        return preparation;
    }

    /**
     * The review prepared so far, or null when no source has asked yet or the preparation failed.
     */
    public ReviewRepositoryPreparer.@Nullable PreparedReview prepared() {
        lock.lock();
        try {
            return prepared;
        } finally {
            lock.unlock();
        }
    }

    public @Nullable SourceAbsenceReason unavailableReason() {
        lock.lock();
        try {
            return unavailable;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Runs the capture's fetch, before its transaction. What it cannot fetch is what {@link #prepare} answers for: a
     * source that never reads the clone is not refused for it.
     */
    public void fetch(Runnable fetch) {
        lock.lock();
        try {
            fetched = true;
            settle(() -> {
                fetch.run();
                return null;
            });
        } finally {
            lock.unlock();
        }
    }

    public ReviewRepositoryPreparer.@Nullable PreparedReview prepare(
            ReviewRepositoryPreparer preparer, ScmCaptureContext capture) {
        lock.lock();
        try {
            if (prepared == null && failure == null && unavailable == null) {
                if (!fetched) throw new IllegalStateException("A capture reads the clone only after its fetch");
                prepared = settle(() -> preparer.prepare(capture));
            }
            if (failure != null) throw failure;
            return prepared;
        } finally {
            lock.unlock();
        }
    }

    private ReviewRepositoryPreparer.@Nullable PreparedReview settle(
            Supplier<ReviewRepositoryPreparer.@Nullable PreparedReview> step) {
        try {
            return step.get();
        } catch (RepositoryFetchException exception) {
            unavailable = SourceAbsenceReason.REPOSITORY_FETCH_FAILED;
        } catch (ReviewRepositoryPreparer.NoReviewBase exception) {
            unavailable = SourceAbsenceReason.REVIEW_BASE_UNAVAILABLE;
        } catch (ItemCaptureException exception) {
            if (exception.code() == ItemCaptureCode.VERSION_UNAVAILABLE)
                unavailable = SourceAbsenceReason.REVIEW_VERSION_UNAVAILABLE;
            else failure = exception;
        } catch (RuntimeException exception) {
            failure = exception;
        }
        return null;
    }
}
