package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.review.AgentRuntimeTestSupport;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequested;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.EarlyApplication;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.interceptor.AsyncExecutionInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

// The agent runtime without a cluster. Every class with these three annotations shares one application, and the lock on
// the replaced client keeps such classes apart, so one class at a time has the sandbox and the model provider.
@MockitoBean(name = "sandboxKubernetesClient", types = KubernetesClient.class, enforceOverride = true)
@Import({AgentRuntimeTestSupport.class, AgentRuntimeTestSupport.Sandbox.class})
@ContextConfiguration(initializers = AgentRuntimeTestSupport.Settings.class, loader = EarlyApplication.class)
class ReviewJobEventListenerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private ReviewJobEventListener listener;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @OwnMock
    private ReviewAssignmentQuery assignments;

    @Test
    void shouldRollBackTheReviewRequestWhenExecutionStopsBeforeEnqueue() {
        var requested = data.scenario();
        long workspace = Objects.requireNonNull(requested.workspace().getId());
        long item = Objects.requireNonNull(requested.item().getId());
        var reviewId = UUID.randomUUID();
        var interrupted = new AtomicBoolean();
        when(assignments.executable(workspace, reviewId, item)).thenAnswer(invocation -> {
            interrupted.set(true);
            throw new IllegalStateException("Simulated crash before enqueue");
        });

        // Keep async advice off the publisher's transaction thread, and join without a clock deadline.
        if (listener instanceof Advised proxy) {
            for (var advisor : proxy.getAdvisors()) {
                if (advisor.getAdvice() instanceof AsyncExecutionInterceptor async) {
                    async.setExecutor(task -> CompletableFuture.runAsync(task, Thread::startVirtualThread)
                            .join());
                }
            }
        }

        var failure = catchThrowable(() -> transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,version_kind,audience)"
                            + " VALUES(?,?,?,'ITEM','native-v1','REQUEST','QUEUED',now(),'ITEM_REVISION','PERSONAL')",
                    reviewId,
                    workspace,
                    item);
            events.publishEvent(new ReviewRequested(reviewId, workspace));
        }));

        assertThat(interrupted).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?", String.class, workspace, reviewId))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_job WHERE workspace_id=? AND review_id=?",
                        Long.class,
                        workspace,
                        reviewId))
                .isZero();
        assertThat(failure).isInstanceOf(IllegalStateException.class).hasMessage("Simulated crash before enqueue");
    }
}
