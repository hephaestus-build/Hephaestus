package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.conversation.spi.PersonalConversationChange;
import de.tum.cit.aet.hephaestus.conversation.spi.PersonalConversationScopeChange;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Carries ledger changes between processes over PostgreSQL {@code LISTEN/NOTIFY}. Every {@link ConversationLedgerEvents}
 * event becomes a notification on {@link #CHANNEL} inside the transaction that published it, so PostgreSQL delivers
 * it only when that transaction commits. The payload is the event itself; a listener reads the rows. A partial answer
 * is the exception: its frames carry it, {@link ConversationTurnProgress} keeps it, and listeners learn of it as a change of
 * its running turn.
 *
 * <p>The first {@link #subscribe} opens one dedicated connection outside the pool and keeps it for the life of the
 * process. Notifications sent while that connection is down are lost, so after every (re)connect each listener is
 * told to {@link Listener#resync} and read the state it cares about again.
 */
@Component
public class ConversationLedgerNotifications implements DisposableBean {

    public static final String CHANNEL = "conversation_ledger";

    private static final Logger log = LoggerFactory.getLogger(ConversationLedgerNotifications.class);

    /** How long one wait for notifications blocks; each wait ends with a query that proves the connection alive. */
    private static final int WAIT_MILLIS = 10_000;

    private static final Duration MAX_BACKOFF = Duration.ofSeconds(30);

    /** Receives the ledger changes of every process. Called on the listener thread, so it must return quickly. */
    public interface Listener {
        void turnChanged(ConversationLedgerEvents.TurnChanged change);

        default void entryChanged(ConversationLedgerEvents.EntryChanged change) {}

        default void readChanged(ConversationLedgerEvents.ReadChanged change) {}

        default void contextChanged(ConversationLedgerEvents.ContextChanged change) {}

        /** A removal raised the generation of the account's conversation. A null workspace is the account's own. */
        default void scopeChanged(@Nullable Long workspaceId, long accountId) {}

        default void personalChanged(PersonalConversationChange change) {}

        /** Changes made while the connection was down were missed: read the current state again. */
        default void resync() {}
    }

    private final ConversationTurnRepository turns;
    private final ConversationTurnProgress progress;
    private final DataSourceProperties dataSource;
    private final ObjectMapper mapper;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile @Nullable Thread thread;
    private volatile boolean running = true;

    public ConversationLedgerNotifications(
            ConversationTurnRepository turns,
            ConversationTurnProgress progress,
            DataSourceProperties dataSource,
            ObjectMapper mapper) {
        this.turns = turns;
        this.progress = progress;
        this.dataSource = dataSource;
        this.mapper = mapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void notify(ConversationLedgerEvents.LedgerChanged change) {
        turns.notifyLedger(
                CHANNEL,
                mapper.writerFor(ConversationLedgerEvents.LedgerChanged.class).writeValueAsString(change));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void notifyPersonal(PersonalConversationChange change) {
        notify(new ConversationLedgerEvents.PersonalChanged(change));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void notifyPersonalScope(PersonalConversationScopeChange change) {
        notify(new ConversationLedgerEvents.PersonalScopeChanged(change.accountId()));
    }

    /** Starts listening on first use. The listener stays registered until the process stops. */
    public void subscribe(Listener listener) {
        listeners.add(listener);
        startListening();
    }

    /** Starts listening, so this process keeps the partial answers of running turns ({@link ConversationTurnProgress}). */
    public void startListening() {
        synchronized (this) {
            if (thread == null && running) {
                thread = Thread.ofPlatform()
                        .name("conversation-ledger-listener")
                        .daemon(true)
                        .start(this::listen);
            }
        }
    }

    private void listen() {
        Duration backoff = Duration.ofSeconds(1);
        while (running) {
            try (Connection connection = DriverManager.getConnection(
                            dataSource.determineUrl(), dataSource.determineUsername(), dataSource.determinePassword());
                    Statement statement = connection.createStatement()) {
                statement.execute("LISTEN " + CHANNEL);
                PGConnection notifications = connection.unwrap(PGConnection.class);
                backoff = Duration.ofSeconds(1);
                progress.resync();
                listeners.forEach(ConversationLedgerNotifications::resync);
                while (running) {
                    PGNotification[] received = notifications.getNotifications(WAIT_MILLIS);
                    if (received != null) {
                        for (PGNotification notification : received) {
                            dispatch(notification.getParameter());
                        }
                    }
                    statement.execute("SELECT 1");
                }
            } catch (SQLException | RuntimeException e) {
                if (!running) {
                    return;
                }
                log.warn(
                        "Hephaestus ledger notifications lost their connection; reconnecting in {}: {}",
                        backoff,
                        e.getClass().getSimpleName());
                try {
                    Thread.sleep(backoff.toMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                backoff = backoff.multipliedBy(2).compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : backoff.multipliedBy(2);
            }
        }
    }

    void dispatch(String payload) {
        ConversationLedgerEvents.LedgerChanged change;
        try {
            change = mapper.readValue(payload, ConversationLedgerEvents.LedgerChanged.class);
        } catch (JacksonException malformed) {
            // The class only: a parser message can quote the notification's payload.
            log.warn(
                    "Ignoring a malformed Hephaestus ledger notification: {}",
                    malformed.getClass().getSimpleName());
            return;
        }
        if (change instanceof ConversationLedgerEvents.ProgressChanged frame) {
            // A completed partial answer reaches listeners as the change of its running turn.
            if (frame.turnId() != null
                    && frame.conversationId() != null
                    && turns.admitsFrame(
                            frame.workspaceId(),
                            frame.accountId(),
                            frame.conversationId(),
                            frame.turnId(),
                            frame.attempt(),
                            frame.scopeEpoch())) {
                progress.accept(frame).ifPresent(this::deliverTurnChanged);
            }
            return;
        }
        if (change instanceof ConversationLedgerEvents.TurnChanged turn) {
            progress.changed(turn);
        }
        if (change instanceof ConversationLedgerEvents.ScopeChanged scope) {
            progress.scopeChanged(scope);
        }
        // Before any listener, so a stream's snapshot after the change reads no partial answer from before it.
        if (change instanceof ConversationLedgerEvents.ContextChanged context) {
            progress.contextChanged(context);
        }
        for (Listener listener : listeners) {
            switch (change) {
                case ConversationLedgerEvents.TurnChanged turn -> deliver(() -> listener.turnChanged(turn));
                case ConversationLedgerEvents.EntryChanged entry -> deliver(() -> listener.entryChanged(entry));
                case ConversationLedgerEvents.ReadChanged read -> deliver(() -> listener.readChanged(read));
                case ConversationLedgerEvents.ContextChanged context -> deliver(() -> listener.contextChanged(context));
                case ConversationLedgerEvents.ScopeChanged scope ->
                    deliver(() -> listener.scopeChanged(scope.workspaceId(), scope.accountId()));
                case ConversationLedgerEvents.PersonalChanged personal ->
                    deliver(() -> listener.personalChanged(personal.change()));
                case ConversationLedgerEvents.PersonalScopeChanged personal ->
                    deliver(() -> listener.scopeChanged(null, personal.accountId()));
                case ConversationLedgerEvents.ProgressChanged ignored -> {}
            }
        }
    }

    private void deliverTurnChanged(ConversationLedgerEvents.TurnChanged turn) {
        for (Listener listener : listeners) {
            deliver(() -> listener.turnChanged(turn));
        }
    }

    private static void resync(Listener listener) {
        deliver(listener::resync);
    }

    private static void deliver(Runnable delivery) {
        try {
            delivery.run();
        } catch (RuntimeException e) {
            log.warn("A Hephaestus ledger listener failed", e);
        }
    }

    @Override
    public void destroy() {
        running = false;
        Thread listening = thread;
        if (listening != null) {
            listening.interrupt();
        }
    }
}
