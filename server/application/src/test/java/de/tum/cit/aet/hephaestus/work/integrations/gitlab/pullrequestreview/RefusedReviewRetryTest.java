package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;

class RefusedReviewRetryTest extends BaseUnitTest {

    private static final RuntimeException REFUSED = refusal("A GitLab review requires a resolved author", "23514");

    @Test
    void shouldReturnTheSecondAttemptOfARefusedWrite() {
        var failures = new ArrayDeque<>(List.of(REFUSED));

        assertThat(RefusedReviewRetry.run(() -> attempt(failures))).isEqualTo("stored");
    }

    /** A refusal again and any other failure both leave the write unstored, so both end as the failure of the retry. */
    @Test
    void shouldReportEachFailureOfTheSecondAttemptAsAFailedRetry() {
        for (RuntimeException second : List.of(REFUSED, new IllegalStateException("another reason"))) {
            var failures = new ArrayDeque<>(List.of(REFUSED, second));

            assertThatThrownBy(() -> RefusedReviewRetry.run(() -> attempt(failures)))
                    .isInstanceOf(RefusedReviewRetry.Failed.class)
                    .hasCause(second);
        }
    }

    /** A lock conflict stops the whole pass, so it keeps its type. */
    @Test
    void shouldKeepTheTypeOfALockConflictInTheSecondAttempt() {
        var conflict = new PessimisticLockingFailureException("conflict");
        var failures = new ArrayDeque<>(List.of(REFUSED, conflict));

        assertThatThrownBy(() -> RefusedReviewRetry.run(() -> attempt(failures)))
                .isSameAs(conflict);
    }

    @Test
    void shouldRetryOnlyTheReviewGuardsRefusal() {
        for (RuntimeException other : List.of(
                refusal("new row violates check constraint", "23514"),
                refusal("A GitLab review requires a resolved author", "23505"))) {
            var failures = new ArrayDeque<>(List.of(other));

            assertThatThrownBy(() -> RefusedReviewRetry.run(() -> attempt(failures)))
                    .isSameAs(other);
        }
    }

    /** Fails with the next of {@code failures}, and succeeds when none is left. */
    private static String attempt(Deque<RuntimeException> failures) {
        RuntimeException next = failures.poll();
        if (next != null) throw next;
        return "stored";
    }

    private static RuntimeException refusal(String message, String state) {
        return new DataIntegrityViolationException("insert", new SQLException("ERROR: " + message, state));
    }
}
