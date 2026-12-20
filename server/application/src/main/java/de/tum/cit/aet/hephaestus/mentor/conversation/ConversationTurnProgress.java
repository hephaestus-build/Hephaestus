package de.tum.cit.aet.hephaestus.mentor.conversation;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The partial answers of running attempts, kept in memory only. The conversation sandbox, an attempt's one writer, sends
 * each partial answer as a change to the one before it, with a whole snapshot at least every two seconds; any server
 * forwards it in {@link ConversationLedgerEvents.ProgressChanged} frames. Each process that listens to the ledger rebuilds
 * the snapshots here.
 *
 * <p>Nothing here is stored. A process that starts, reconnects or misses a frame shows no partial answer until the next
 * whole snapshot. The answer itself is stored once, when its attempt ends ({@link ConversationTurnService#end}). So a
 * growing answer is not written again and again, and its write-ahead log stays near the size of the answer.
 */
@Component
public class ConversationTurnProgress {

    /** The largest snapshot kept; a larger one is dropped, and the reader shows the last one it kept. */
    public static final int MAX_SNAPSHOT_CHARS = 256 * 1024;

    /** The largest update that the gateway passes. */
    public static final int MAX_UPDATE_BYTES = GatewayLimits.MAX_TURN_UPDATE_BYTES;

    /** Raw bytes in one frame: Base64 and the frame's fields stay below PostgreSQL's 8000-byte notification limit. */
    static final int FRAME_BYTES = 4096;

    private static final int MAX_FRAMES = MAX_UPDATE_BYTES / FRAME_BYTES + 1;

    /**
     * One update of a partial answer: the previous snapshot's text with {@code text} put between its first {@code
     * prefix} and last {@code suffix} characters. A base of {@code 0} makes {@code text} the whole snapshot.
     */
    // Read from the loop's request and from notifications, either of which may lack the text.
    public record Update(
            long sequence,
            long baseSequence,
            int prefix,
            int suffix,
            @Nullable String text) {}

    private record Attempt(long workspaceId, long accountId, UUID turnId, int attempt) {}

    /** @param callsOnly whether a context change dropped its words and kept only the feedback it called */
    private record Snapshot(long scopeEpoch, long sequence, String text, boolean callsOnly) {}

    private static final class Assembly {
        private final long scopeEpoch;
        private final long sequence;
        private final int count;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private int next;

        private Assembly(long scopeEpoch, long sequence, int count) {
            this.scopeEpoch = scopeEpoch;
            this.sequence = sequence;
            this.count = count;
        }
    }

    private final ObjectMapper mapper;
    private final ConversationRepository conversations;

    private final Cache<Attempt, Snapshot> snapshots = Caffeine.newBuilder()
            // Longer than any attempt runs; a turn that ends removes its snapshot before (changed).
            .expireAfterWrite(Duration.ofMinutes(20))
            .maximumWeight(16L * 1024 * 1024)
            .weigher((Attempt attempt, Snapshot snapshot) ->
                    Math.max(1, snapshot.text().length() * 2))
            .build();

    private final Cache<Attempt, Assembly> assemblies = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(10))
            .maximumSize(64)
            .build();

    public ConversationTurnProgress(ObjectMapper mapper, ConversationRepository conversations) {
        this.mapper = mapper;
        this.conversations = conversations;
    }

    /** The newest partial answer of the turn's running attempt, or {@code null} when this process has none. */
    public @Nullable JsonNode snapshot(ConversationTurn turn) {
        if (turn.getStatus() != ConversationTurn.Status.RUNNING) {
            return null;
        }
        Snapshot kept = snapshots.getIfPresent(key(turn));
        return kept == null || kept.callsOnly() ? null : snapshotForSettlement(turn);
    }

    /**
     * Whether this process still keeps the words of the attempt's partial answer: a live stream sends one only then, so
     * an event read before a context change is not sent after it.
     */
    public boolean keepsPartial(long workspaceId, long accountId, UUID turnId, int attempt) {
        Snapshot kept = snapshots.getIfPresent(new Attempt(workspaceId, accountId, turnId, attempt));
        return kept != null && !kept.callsOnly();
    }

    /**
     * The newest partial answer of the attempt that this process heard, running or stopped, or {@code null}: what
     * readers may have seen when the attempt ends.
     */
    public @Nullable JsonNode snapshotForSettlement(ConversationTurn turn) {
        Attempt key = key(turn);
        Snapshot snapshot = snapshots.getIfPresent(key);
        if (snapshot == null) {
            return null;
        }
        if (conversations.readScopeEpoch(key.workspaceId(), key.accountId()).orElse(-1L) != snapshot.scopeEpoch()) {
            snapshots.asMap().remove(key, snapshot);
            return null;
        }
        // Parsed when read, so a process that only listens keeps text and parses nothing.
        try {
            JsonNode json = mapper.readTree(snapshot.text());
            return json.isObject() ? json : null;
        } catch (JacksonException malformed) {
            return null;
        }
    }

    private static Attempt key(ConversationTurn turn) {
        return new Attempt(turn.getWorkspaceId(), turn.getAccountId(), turn.getId(), turn.getAttempt());
    }

    /**
     * Takes one frame. Frames of one update arrive in order on the ledger's one connection; any gap drops the update.
     *
     * @return the change that readers learn of, once the frame completes an update that changed the snapshot
     */
    Optional<ConversationLedgerEvents.TurnChanged> accept(ConversationLedgerEvents.ProgressChanged frame) {
        // A notification is parsed without validation, so any field may be missing.
        if (frame.data() == null
                || frame.turnId() == null
                || frame.conversationId() == null
                || frame.surface() == null
                || frame.count() < 1
                || frame.count() > MAX_FRAMES
                || frame.index() < 0
                || frame.index() >= frame.count()) {
            return Optional.empty();
        }
        Attempt attempt = new Attempt(frame.workspaceId(), frame.accountId(), frame.turnId(), frame.attempt());
        if (frame.index() == 0) {
            assemblies.put(attempt, new Assembly(frame.scopeEpoch(), frame.sequence(), frame.count()));
        }
        Assembly assembly = assemblies.getIfPresent(attempt);
        if (assembly == null
                || assembly.scopeEpoch != frame.scopeEpoch()
                || assembly.sequence != frame.sequence()
                || assembly.count != frame.count()
                || assembly.next != frame.index()) {
            assemblies.invalidate(attempt);
            return Optional.empty();
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(frame.data());
        } catch (IllegalArgumentException malformed) {
            assemblies.invalidate(attempt);
            return Optional.empty();
        }
        if (bytes.length > FRAME_BYTES || assembly.bytes.size() + bytes.length > MAX_UPDATE_BYTES) {
            assemblies.invalidate(attempt);
            return Optional.empty();
        }
        assembly.bytes.writeBytes(bytes);
        if (++assembly.next < assembly.count) {
            return Optional.empty();
        }
        assemblies.invalidate(attempt);
        return apply(attempt, frame.scopeEpoch(), assembly.bytes.toByteArray())
                ? Optional.of(new ConversationLedgerEvents.TurnChanged(
                        frame.workspaceId(),
                        frame.conversationId(),
                        frame.accountId(),
                        frame.turnId(),
                        ConversationTurn.Status.RUNNING,
                        frame.surface(),
                        frame.attempt()))
                : Optional.empty();
    }

    private boolean apply(Attempt attempt, long scopeEpoch, byte[] json) {
        try {
            Update update = mapper.readValue(json, Update.class);
            Snapshot prior = snapshots.getIfPresent(attempt);
            String change = update.text();
            if (change == null || update.prefix() < 0 || update.suffix() < 0) {
                return false;
            }
            String text;
            // A whole snapshot always replaces the kept one: one connection receives frames in commit order, so it is
            // the newest whatever its sender's clock says. A change applies only to the snapshot it was made from.
            if (update.baseSequence() == 0) {
                if (update.prefix() != 0 || update.suffix() != 0) {
                    return false;
                }
                text = change;
            } else {
                if (prior == null
                        || prior.callsOnly()
                        || prior.scopeEpoch() != scopeEpoch
                        || prior.sequence() != update.baseSequence()
                        || (long) update.prefix() + update.suffix()
                                > prior.text().length()) {
                    return false;
                }
                text = prior.text().substring(0, update.prefix())
                        + change
                        + prior.text().substring(prior.text().length() - update.suffix());
            }
            if (text.length() > MAX_SNAPSHOT_CHARS) {
                return false;
            }
            snapshots.put(attempt, new Snapshot(scopeEpoch, update.sequence(), text, false));
            return true;
        } catch (JacksonException | IllegalArgumentException malformed) {
            // A malformed update costs only progress, which the next whole snapshot replaces.
            return false;
        }
    }

    /**
     * Forgets the turn's partial answers once it no longer runs. A stopped turn keeps them: its end, on any server,
     * reads what readers may have seen. Its end changes nothing that a later change could tell, so they go when they
     * expire.
     */
    void changed(ConversationLedgerEvents.TurnChanged change) {
        if (change.status() == ConversationTurn.Status.RUNNING || change.status() == ConversationTurn.Status.STOPPED) {
            return;
        }
        snapshots.asMap().keySet().removeIf(key -> key.turnId().equals(change.turnId()));
        assemblies.asMap().keySet().removeIf(key -> key.turnId().equals(change.turnId()));
    }

    void scopeChanged(ConversationLedgerEvents.ScopeChanged change) {
        snapshots
                .asMap()
                .keySet()
                .removeIf(key -> key.workspaceId() == change.workspaceId() && key.accountId() == change.accountId());
        assemblies
                .asMap()
                .keySet()
                .removeIf(key -> key.workspaceId() == change.workspaceId() && key.accountId() == change.accountId());
    }

    /**
     * What the workspace's turns may read changed, so no reader sees a partial answer that may hold what changed. Each
     * running attempt keeps the feedback it called, without its words, for the settlement of its end
     * ({@link #snapshotForSettlement}): the person may have seen that feedback. Its sandbox is revoked, so no later frame
     * of the attempt is written.
     */
    void contextChanged(ConversationLedgerEvents.ContextChanged change) {
        snapshots
                .asMap()
                .replaceAll((key, snapshot) -> key.workspaceId() != change.workspaceId()
                                || !change.reaches(key.accountId())
                                || snapshot.callsOnly()
                        ? snapshot
                        : new Snapshot(snapshot.scopeEpoch(), snapshot.sequence(), callsOnly(snapshot.text()), true));
        assemblies
                .asMap()
                .keySet()
                .removeIf(key -> key.workspaceId() == change.workspaceId() && change.reaches(key.accountId()));
    }

    private String callsOnly(String text) {
        try {
            return ConversationPiEntries.feedbackCallsOnly(mapper.readTree(text));
        } catch (JacksonException malformed) {
            return "{}";
        }
    }

    /** Frames were missed, including possible removals. Wait for the next whole snapshot. */
    void resync() {
        snapshots.invalidateAll();
        assemblies.invalidateAll();
    }

    /**
     * Whether an update from the loop could be one of its attempt's updates: a sequence after its base, and a whole
     * snapshot that readers would keep. Whether a change applies, only a reader with its base knows.
     */
    public static boolean wellFormed(Update update) {
        String text = update.text();
        if (text == null
                || update.sequence() <= 0
                || update.baseSequence() < 0
                || update.baseSequence() >= update.sequence()
                || update.prefix() < 0
                || update.suffix() < 0) {
            return false;
        }
        return update.baseSequence() != 0
                || (update.prefix() == 0 && update.suffix() == 0 && text.length() <= MAX_SNAPSHOT_CHARS);
    }

    /**
     * The frames that carry one update, or none for an update larger than readers take ({@link #MAX_UPDATE_BYTES}).
     */
    List<ConversationLedgerEvents.ProgressChanged> frames(
            long workspaceId,
            UUID conversationId,
            long accountId,
            UUID turnId,
            ConversationTurn.Surface surface,
            int attempt,
            long scopeEpoch,
            Update update) {
        byte[] json = mapper.writeValueAsBytes(update);
        if (json.length > MAX_UPDATE_BYTES) {
            return List.of();
        }
        int count = Math.max(1, (json.length + FRAME_BYTES - 1) / FRAME_BYTES);
        List<ConversationLedgerEvents.ProgressChanged> frames = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int from = index * FRAME_BYTES;
            int to = Math.min(json.length, from + FRAME_BYTES);
            frames.add(new ConversationLedgerEvents.ProgressChanged(
                    workspaceId,
                    conversationId,
                    accountId,
                    turnId,
                    surface,
                    attempt,
                    scopeEpoch,
                    update.sequence(),
                    index,
                    count,
                    Base64.getEncoder().encodeToString(Arrays.copyOfRange(json, from, to))));
        }
        return frames;
    }
}
