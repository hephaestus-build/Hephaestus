package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyOutcome;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hephaestus's own Slack replies to a person, which the person's erasure deletes through the outbox. The request's
 * frozen selection names the replies, and the outbox action of each reply says what its delete came to.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class PersonDataReplyDeletions {
    /** How long a waiting request rests between two cheap checks of its deletes. */
    static final Duration CHECK_AGAIN = Duration.ofSeconds(30);
    /** The erasure stops waiting for a Slack reply deletion 24 hours after it requests the deletion. */
    static final Duration LIMIT = Duration.ofHours(24);

    private final SlackDeliveries deliveries;
    private final ErasureReplyRemovals slack;
    private final ActorPlaces places;

    /** A reply locator includes the question and message timestamp, or the DM, first question and answer count. */
    public static String reviewedReply(long workspaceId, String locator) {
        return digest(workspaceId, "reviewed-reply-v1\n" + locator);
    }

    /**
     * Names one copy outside Hephaestus without its locator: the SHA-256 of its workspace and text. The workspace is
     * digits, so the first line break ends it and two copies never share the hashed text.
     */
    static String digest(long workspaceId, String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest((workspaceId + "\n" + text).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Every Java runtime provides SHA-256", impossible);
        }
    }

    /**
     * Asks once for the delete of each frozen reply, and says how the ended deletes came out. A reply that is missing in
     * the answer can still go. Call it without a lock on the account or the request, because it waits for an attempt
     * that is ending.
     *
     * @param since when the request began. A delete that failed before answers something else, and is asked for again
     */
    @Transactional
    public Map<ExternalDelivery, ErasureReplyOutcome> delete(@Nullable PersonDataSelection frozen, Instant since) {
        var byWorkspace = new TreeMap<Long, List<String>>();
        for (var reply : SlackReplyRows.messages(frozen))
            byWorkspace
                    .computeIfAbsent(reply.workspaceId(), _ -> new ArrayList<>())
                    .add(reply.locator());
        var outcomes = new HashMap<ExternalDelivery, ErasureReplyOutcome>();
        places.inOwnWorkspaces(
                byWorkspace.keySet(),
                workspace -> slack.remove(workspace, Objects.requireNonNull(byWorkspace.get(workspace)), since, LIMIT)
                        .forEach(
                                (locator, outcome) -> outcomes.put(new ExternalDelivery(workspace, locator), outcome)));
        return outcomes;
    }

    /** Whether the outbox still works on the delete of a frozen reply. */
    @Transactional(readOnly = true)
    public boolean stillDeleting(@Nullable PersonDataSelection frozen) {
        return slack.anyRunning(SlackReplyRows.messages(frozen).stream()
                .map(ExternalDelivery::locator)
                .toList());
    }

    /**
     * Whether an answer may be on its way to the account's Slack DM now. The send was admitted before the erasure,
     * which refuses every later one, and its end says whether Slack has the answer. Such an answer is waited for at
     * most {@link SlackDeliveries#SEND_LIMIT} after the send starts. An answer without a receipt is then listed as unconfirmed.
     */
    @Transactional(readOnly = true)
    public boolean sending(@Nullable Long account) {
        return account != null && deliveries.forAccount(account).sending();
    }
}
