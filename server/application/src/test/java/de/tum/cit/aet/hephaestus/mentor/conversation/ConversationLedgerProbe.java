package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Hears this process's ledger notifications in a test. One probe listens on each context's notifications for the life
 * of that context, so a test registers nothing it must remove.
 */
public final class ConversationLedgerProbe implements ConversationLedgerNotifications.Listener {

    /** A workspace that does not exist, so only the change of a probe names it. */
    private static final long NO_WORKSPACE = -1;

    /** Weak, so that a probe does not hold the context that it listened on. */
    private static final Map<ConversationLedgerNotifications, ConversationLedgerProbe> PROBES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private final Set<UUID> heardTurns = ConcurrentHashMap.newKeySet();

    private ConversationLedgerProbe() {}

    public static ConversationLedgerProbe on(ConversationLedgerNotifications notifications) {
        return PROBES.computeIfAbsent(notifications, listening -> {
            ConversationLedgerProbe probe = new ConversationLedgerProbe();
            listening.subscribe(probe);
            return probe;
        });
    }

    @Override
    public void turnChanged(ConversationLedgerEvents.TurnChanged change) {
        if (change.workspaceId() == NO_WORKSPACE) heardTurns.add(change.turnId());
    }

    @Override
    public void entryChanged(ConversationLedgerEvents.EntryChanged change) {}

    /** Returns once this process receives ledger notifications, so a change the test makes next is not missed. */
    public void awaitListening(TransactionTemplate transactions, ConversationTurnRepository turns, Duration wait) {
        UUID probe = UUID.randomUUID();
        await().atMost(wait).until(() -> {
            transactions.executeWithoutResult(status -> turns.notifyLedger(
                    ConversationLedgerNotifications.CHANNEL,
                    "{\"type\":\"turn\",\"workspaceId\":" + NO_WORKSPACE + ",\"conversationId\":\"" + UUID.randomUUID()
                            + "\",\"turnId\":\"" + probe
                            + "\",\"status\":\"QUEUED\",\"surface\":\"APP\",\"attempt\":0}"));
            return heardTurns.remove(probe);
        });
    }
}
