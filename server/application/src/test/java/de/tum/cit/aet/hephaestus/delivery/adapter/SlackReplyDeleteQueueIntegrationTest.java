package de.tum.cit.aet.hephaestus.delivery.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyQueue;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** The action that deletes a reply exists only with the erasure step that queued it. */
class SlackReplyDeleteQueueIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ErasureReplyQueue queue;

    @Autowired
    private TransactionTemplate transactions;

    private final UUID request = UUID.randomUUID();
    private final UUID reply = UUID.randomUUID();
    private long workspace;

    @BeforeEach
    void setUpWorkspace() {
        String suffix = request.toString().substring(0, 8);
        workspace = createWorkspace(
                        "reply-queue-" + suffix,
                        "Reply queue",
                        "reply-queue-" + suffix,
                        AccountType.ORG,
                        persistUser("reply-queue-" + suffix))
                .getId();
    }

    @Test
    void shouldKeepTheActionOnlyWhenTheErasureStepCommits() {
        transactions.executeWithoutResult(step -> {
            queue.enqueue(request, reply, workspace);
            step.setRollbackOnly();
        });
        assertThat(actions()).isZero();

        transactions.executeWithoutResult(step -> queue.enqueue(request, reply, workspace));
        assertThat(actions()).isOne();
    }

    @Test
    void shouldRefuseToQueueOutsideTheErasureStep() {
        assertThatThrownBy(() -> queue.enqueue(request, reply, workspace))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(actions()).isZero();
    }

    private @Nullable Long actions() {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT count(*) FROM agent_action WHERE idempotency_key = ?",
                        Long.class,
                        "erasure-reply:" + reply);
    }
}
