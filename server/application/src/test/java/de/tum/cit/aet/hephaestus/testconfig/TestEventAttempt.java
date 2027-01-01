package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.mentoring.handler.events.MentoringEventHandling;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Runs handler writes without recording their steps. Tests of retries dispatch a stored event. */
public record TestEventAttempt(Instant eventReceipt, TransactionTemplate transactions, boolean isTooLateToRespond)
        implements EventSteps {

    public static <T> void handle(EventHandler handler, T payload) {
        handle(handler, payload, receivedAt(Instant.now()));
    }

    public static <T> void handle(EventHandler handler, T payload, EventSteps steps) {
        handleIn(null, handler, payload, steps);
    }

    public static <T> void handleIn(@Nullable Long workspaceId, EventHandler handler, T payload, EventSteps steps) {
        handleIn(workspaceId, null, handler, payload, steps);
    }

    public static <T> void handleIn(
            @Nullable Long workspaceId,
            @Nullable Long connectionId,
            EventHandler handler,
            T payload,
            EventSteps steps) {
        var transaction =
                steps instanceof TestEventAttempt test ? test.transactions() : new PassThroughTransactionTemplate();
        configure(handler, transaction);
        // The dispatch of a stored event binds the workspace that the event names.
        Runnable handling = () -> ReflectionTestUtils.invokeMethod(
                handler,
                "handlePayload",
                new Event(
                        handler.tool(),
                        handler.eventName(),
                        workspaceId,
                        Objects.requireNonNullElseGet(steps.eventReceipt(), Instant::now),
                        "",
                        null,
                        connectionId),
                payload,
                steps);
        if (workspaceId == null) handling.run();
        else OrganizationJobs.workspace(workspaceId).run(handling);
    }

    public static <T> void handleTooLate(EventHandler handler, T payload) {
        handle(handler, payload, new TestEventAttempt(Instant.now(), new PassThroughTransactionTemplate(), true));
    }

    /** Dispatches a delivery for tests that exercise the stored sender. */
    public static void handle(EventHandler handler, ProviderEvent event) {
        handle(handler, event, new PassThroughTransactionTemplate(), JsonMapper.shared());
    }

    static void handle(
            EventHandler handler, ProviderEvent event, TransactionTemplate transactions, ObjectMapper mapper) {
        configure(handler, transactions, mapper);
        StoredEventHandling.dispatchWithoutStore(handler, event, transactions);
    }

    public static void configure(EventHandler handler, TransactionTemplate transactions) {
        configure(handler, transactions, JsonMapper.shared());
    }

    public static void configure(EventHandler handler, TransactionTemplate transactions, ObjectMapper mapper) {
        if ((handler instanceof WorkEventHandling<?>
                        || handler instanceof MentoringEventHandling<?>
                        || handler instanceof ProviderEventHandling<?>)
                && ReflectionTestUtils.getField(handler, "eventMapper") == null) {
            ReflectionTestUtils.invokeMethod(handler, "configureEventHandling", mapper, transactions);
        }
    }

    public static TestEventAttempt receivedAt(Instant receivedAt) {
        return receivedAt(receivedAt, new PassThroughTransactionTemplate());
    }

    static TestEventAttempt receivedAt(Instant receivedAt, TransactionTemplate transactions) {
        return new TestEventAttempt(receivedAt, transactions, false);
    }

    @Override
    public boolean claimEvent() {
        return true;
    }

    @Override
    public boolean claim(String step) {
        return true;
    }

    @Override
    public boolean completed(String step) {
        return false;
    }

    @Override
    public void unanswered(Unanswered reason) {}

    @Override
    public boolean isLastCounted() {
        return false;
    }
}
