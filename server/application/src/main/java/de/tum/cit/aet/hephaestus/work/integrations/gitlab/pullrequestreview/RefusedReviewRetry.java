package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview;

import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.io.Serial;
import java.sql.SQLException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.ConcurrencyFailureException;

/**
 * One more attempt for a sync write whose review the database refused because an erasure removed the reviewer during
 * the write (#6208).
 */
public final class RefusedReviewRetry {

    private RefusedReviewRetry() {}

    /**
     * Runs {@code write}, which opens its own transaction, and runs it once more if the review guard refused it. An
     * erasure committed between the check of the reviewer and the insert of the review. The second transaction reads
     * the erasure and skips the review.
     *
     * @throws Failed if the second attempt fails too, for any reason but a lock conflict, which stays typed
     */
    public static <T extends @Nullable Object> T run(Supplier<T> write) {
        try {
            return write.get();
        } catch (RuntimeException failure) {
            if (!refused(failure)) throw failure;
        }
        try {
            return write.get();
        } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
            throw conflict;
        } catch (RuntimeException failure) {
            throw new Failed(failure);
        }
    }

    /** Whether the review guard refused a GitLab review that names no author after the erasure of its reviewer. */
    public static boolean refused(Throwable failure) {
        return NestedExceptionUtils.getMostSpecificCause(failure) instanceof SQLException sql
                && "23514".equals(sql.getSQLState())
                && sql.getMessage() != null
                && sql.getMessage().contains("A GitLab review requires a resolved author");
    }

    /** The second attempt failed, so a pass that holds this write must not complete: the write is not stored. */
    public static final class Failed extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        Failed(RuntimeException cause) {
            super("The second attempt of a write with a refused review failed", cause);
        }
    }
}
