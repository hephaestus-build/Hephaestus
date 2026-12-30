package de.tum.cit.aet.hephaestus.work.events;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedJson;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Reads the payload before the handler starts its work. */
public abstract class WorkEventHandling<T> implements EventHandler {
    private @Nullable ObjectMapper eventMapper;
    private @Nullable TransactionTemplate eventTransactions;

    @Autowired
    void configureEventHandling(ObjectMapper mapper, TransactionTemplate transactions) {
        eventMapper = mapper;
        eventTransactions = transactions;
    }

    protected abstract Class<T> payloadType();

    protected abstract void handlePayload(Event delivery, T payload, EventSteps steps);

    @Override
    public Answer handle(Event event, EventSteps steps) {
        T payload;
        try {
            var mapper = Objects.requireNonNull(eventMapper);
            payload = event.connection() instanceof VerifiedJson verified
                    ? mapper.treeToValue(verified.payload(), payloadType())
                    : mapper.readValue(event.content(), payloadType());
        } catch (JacksonException failure) {
            Throwable root = failure;
            for (int depth = 0; depth < 16 && root.getCause() != null; depth++) {
                root = Objects.requireNonNull(root.getCause());
            }
            return new Answer.Unreadable(root.getClass().getName());
        }
        if (payload == null) return new Answer.Unreadable("");
        if (event.workspaceId() != null && event.connectionId() != null) {
            return ScmReadTarget.withConnection(event.workspaceId(), event.connectionId(), () -> {
                handlePayload(event, payload, steps);
                return new Answer.Done();
            });
        }
        handlePayload(event, payload, steps);
        return new Answer.Done();
    }

    protected void writeOnce(EventSteps steps, Runnable writes) {
        Objects.requireNonNull(eventTransactions).executeWithoutResult(status -> {
            if (steps.claimEvent()) writes.run();
        });
    }
}
