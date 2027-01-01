package de.tum.cit.aet.hephaestus.context.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class AdmittedSourceOperationsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private SourceOperations operations;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldAllowOnlyTheLocalRecheckInACallerTransaction() {
        var access = new SourceOperations.Access(1, 7, "review", "review-id", 1, "PERSONAL");
        transactions.executeWithoutResult(status -> {
            assertThatThrownBy(() -> operations.capture(access, "9", "v2"))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThat(operations.permits(access, "9", "v2", List.of())).isFalse();
        });
    }
}
