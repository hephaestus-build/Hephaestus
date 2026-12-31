package de.tum.cit.aet.hephaestus.platform.evaluation;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnEvaluation
public class EvaluationSnapshot {

    private final List<EvaluationWork> queues;
    private final List<EvaluationWork.Outside> outside;
    private final EvaluationWork.Workspaces workspaces;
    private final TransactionTemplate snapshot;

    EvaluationSnapshot(
            List<EvaluationWork> queues,
            List<EvaluationWork.Outside> outside,
            EvaluationWork.Workspaces workspaces,
            PlatformTransactionManager transactions) {
        this.queues = queues;
        this.outside = outside;
        this.workspaces = workspaces;
        // A provider event can finish in one transaction and leave a run behind. One snapshot must see both queues.
        snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /**
     * Work moves between the queues and another process in both directions. So the other process answers before the
     * queues and after them: work that moves once during this read is in at least one of the three answers.
     */
    public List<EvaluationWork.Item> read() {
        var items = new LinkedHashSet<>(outside());
        items.addAll(Objects.requireNonNull(snapshot.execute(status -> {
            var workspaceIds = workspaces.ids();
            return queues.stream()
                    .flatMap(queue -> queue.items(workspaceIds).stream())
                    .toList();
        })));
        items.addAll(outside());
        return List.copyOf(items);
    }

    private List<EvaluationWork.Item> outside() {
        var workspaceIds = workspaces.ids();
        return outside.stream()
                .flatMap(process -> process.items(workspaceIds).stream())
                .toList();
    }
}
