package de.tum.cit.aet.hephaestus.context.sync.events;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ParsedPayload;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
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
            if (event.connection() instanceof ParsedPayload parsed) {
                if (!parsed.content().equals(event.content())) return new Answer.Skipped();
                payload = mapper.treeToValue(parsed.payload(), payloadType());
            } else {
                payload = mapper.readValue(event.content(), payloadType());
            }
        } catch (JacksonException failure) {
            Throwable root = failure;
            for (int depth = 0; depth < 16 && root.getCause() != null; depth++) {
                root = Objects.requireNonNull(root.getCause());
            }
            return new Answer.Unreadable(root.getClass().getName());
        }
        if (payload == null) return new Answer.Unreadable("");
        if (event.workspaceId() != null && event.connectionId() != null) {
            return WorkReadTarget.withConnection(event.workspaceId(), event.connectionId(), () -> {
                handlePayload(event, payload, steps);
                return new Answer.Done();
            });
        }
        handlePayload(event, payload, steps);
        return new Answer.Done();
    }

    protected void refresh(EventSteps steps, Runnable writes) {
        Objects.requireNonNull(eventTransactions).executeWithoutResult(status -> {
            if (steps.claim("refresh")) writes.run();
        });
    }

    protected void writeOnce(EventSteps steps, Runnable writes) {
        Objects.requireNonNull(eventTransactions).executeWithoutResult(status -> {
            if (steps.claimEvent()) writes.run();
        });
    }
}
