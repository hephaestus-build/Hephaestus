package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The frozen reply records of an erasure request. Decisions cover only the copies that the administrator saw. */
public interface PersonDataReplyDeletions extends ErasureReplyRecord {
    /** How long a waiting request rests between two cheap checks of its deletes. */
    Duration CHECK_AGAIN = Duration.ofSeconds(30);
    /** The erasure stops waiting for a Slack reply deletion 24 hours after it requests the deletion. */
    Duration LIMIT = Duration.ofHours(24);

    /** What the erasure step of the frozen replies does on this pass. */
    enum Gate {
        /** Every frozen reply is gone, or an administrator resolved it. */
        READY,
        /** A delete may still run. */
        WAITING,
        /** Every delete ended, and one reply is neither gone nor resolved. */
        NEEDS_ADMINISTRATOR
    }

    /** Manual decisions and automatic settlements are separate. A failed delete needs its own proof. */
    record Evidence(Set<String> reviewedCopies, Set<String> settledReplies) {
        public Evidence {
            reviewedCopies = Set.copyOf(reviewedCopies);
            settledReplies = Set.copyOf(settledReplies);
        }
    }

    /** A reply locator includes the question and message timestamp, or the DM, first question and answer count. */
    static String reviewedReply(long workspaceId, String locator) {
        return digest(workspaceId, "reviewed-reply-v1\n" + locator);
    }

    /**
     * Names one reply in a settled fact without its locator: the SHA-256 of its workspace and locator. The workspace is
     * digits, so the first line break ends it and two replies never share the hashed text.
     */
    static String digest(long workspaceId, String locator) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest((workspaceId + "\n" + locator).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Every Java runtime provides SHA-256", impossible);
        }
    }

    /** The copies that need the administrator before the erasure can go on. */
    static List<ListedCopy> forAdministrator(List<ListedCopy> copies) {
        return copies.stream()
                .filter(copy -> copy.handler() != CopyHandler.HEPHAESTUS)
                .toList();
    }

    void record(UUID request, PersonDataSelection frozen);

    void remove(UUID request);

    Gate gate(UUID request, PersonDataSelection frozen, @Nullable Evidence recovery);

    boolean sending(@Nullable Long account);

    void recordUnconfirmed(UUID request, PersonDataSelection.RowKey line);

    void settled(UUID request, PersonScope person);

    List<ListedCopy> listed(
            List<ExternalDelivery> deliveries, @Nullable PersonDataSelection frozen, @Nullable UUID request);

    boolean stillDeleting(UUID request);

    void postpone(UUID request);

    void resolve(UUID request, Set<String> reviewed);

    void forget(UUID request);
}
