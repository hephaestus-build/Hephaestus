package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.transport.RequestReplySenderContext;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Fails the integration test during which an outbound HTTP request started while a database transaction was open.
 * Such a request holds a pooled connection and the transaction's locks for as long as the other service takes to
 * answer ({@code docs/contributor/transactions.mdx}). Production counts the same requests in
 * {@code HttpRequestsInTransactions}; this check turns each one into a failure that names its caller.
 *
 * <p>It sees every client that Spring's injected builders build ({@code HttpClientConstructionArchTest}), on the thread
 * that starts the request. A transaction that the test itself opens with {@code @Transactional} is not the application's,
 * so a request inside it is not counted. The code it calls may still do the same in production; other tests cover it.
 * In tests, an {@code @Async} body runs on the caller's thread, inside the caller's transaction, where production runs it
 * on an executor thread without one: such a failure names a test artifact, and the caller decides. A request that a
 * scheduled job starts in a transaction fails whichever test is running then; the failure names that job's thread, and
 * the defect is the job's.
 */
@TestComponent
public class HttpInTransactionCheck implements ObservationHandler<RequestReplySenderContext<?, ?>> {

    private static final Queue<Violation> VIOLATIONS = new ConcurrentLinkedQueue<>();

    /** A request that {@code test} caused inside a transaction. */
    private record Violation(String test, String message) {}

    @Override
    public boolean supportsContext(Observation.Context context) {
        return context instanceof RequestReplySenderContext<?, ?>;
    }

    @Override
    public void onStart(RequestReplySenderContext<?, ?> context) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TestTransaction.isActive()) return;
        VIOLATIONS.add(new Violation(
                CurrentTest.id(),
                "%s in transaction %s on thread %s, called from:%n%s"
                        .formatted(
                                context.getName(),
                                TransactionSynchronizationManager.getCurrentTransactionName(),
                                Thread.currentThread().getName(),
                                applicationFrames())));
    }

    /** The application's own frames of the current stack, the place to fix. */
    private static String applicationFrames() {
        return Arrays.stream(Thread.currentThread().getStackTrace())
                .filter(frame -> frame.getClassName().startsWith("de.tum.cit.aet.hephaestus.")
                        && !frame.getClassName().startsWith(HttpInTransactionCheck.class.getName()))
                .limit(12)
                .map(frame -> "    at " + frame)
                .collect(Collectors.joining(System.lineSeparator()));
    }

    /** Forgets the recorded requests of this test, and of each test that ended, and returns them. */
    public static List<String> reset() {
        List<Violation> found = VIOLATIONS.stream()
                .filter(violation -> CurrentTest.reports(violation.test()))
                .toList();
        VIOLATIONS.removeAll(found);
        return found.stream().map(Violation::message).toList();
    }

    public static void assertNoViolations() {
        assertThat(reset())
                .as("outbound HTTP requests that started inside a database transaction")
                .isEmpty();
    }
}
