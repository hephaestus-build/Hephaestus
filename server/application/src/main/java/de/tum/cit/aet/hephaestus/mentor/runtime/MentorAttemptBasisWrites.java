package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.AttemptBasisWrites;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisEdgeRef;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Records a personal attempt's reads for a reader outside the runtime, and remembers them for the rest of the
 * transaction, so the packet can take in only what was recorded here. An edge that a rolled-back transaction wrote is
 * gone, and so is its memory.
 *
 * <p>The memory is registered with the transaction as a synchronization and ends with it. A transaction that starts
 * inside one (REQUIRES_NEW) neither sees nor keeps it, because Spring suspends the outer transaction's
 * synchronizations, as {@code SnapshotMemo} relies on.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MentorAttemptBasisWrites implements AttemptBasisWrites {
    private final MentorAttempts attempts;
    private final MentorAttemptBasisRecorder recorder;

    /**
     * The one caller is the personal commitments reader, inside {@link MentorAttempts#prepare}: before it reads, the
     * prepare locks the attempt FOR UPDATE and proves that the caller's own lease, by epoch and token, holds it. No
     * reclaim can change the lease before this transaction ends, so the lease that the attempt names here is the
     * caller's, and {@link MentorAttempts#shareLivePersonal} needs no credential. A caller outside that prepare would
     * break this: {@code AccountOwnedWriteAdmissionArchitectureTest} fails the build for any other caller.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long accountId, UUID attemptId, List<BasisEdgeRef> edges) {
        // Shared until commit: a claim, a renew or a commit that would fence the attempt waits for this transaction.
        var attempt = attempts.shareLivePersonal(accountId, attemptId)
                .orElseThrow(() -> new IllegalStateException("The attempt is not the account's live personal attempt"));
        recorder.record(
                attempt,
                edges.stream()
                        .map(edge -> new BasisEdge(edge.kind(), edge.refId(), edge.refRevision(), edge.refAt()))
                        .toList());
        Set<Recorded> recorded = recordedIn(attemptId);
        edges.forEach(edge -> recorded.add(new Recorded(edge.kind(), edge.refId(), edge.refRevision())));
    }

    /** Whether this transaction recorded an edge with the kind, id and revision for the attempt. */
    static boolean recorded(UUID attemptId, BasisKind kind, String refId, @Nullable String refRevision) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return false;
        @Nullable Recordings recordings = recordings();
        @Nullable Set<Recorded> recorded = recordings == null ? null : recordings.byAttempt.get(attemptId);
        return recorded != null && recorded.contains(new Recorded(kind, refId, refRevision));
    }

    /** This transaction's recorded edges of the attempt, registered with the transaction on first use. */
    private static Set<Recorded> recordedIn(UUID attemptId) {
        @Nullable Recordings recordings = recordings();
        if (recordings == null) {
            recordings = new Recordings();
            TransactionSynchronizationManager.registerSynchronization(recordings);
        }
        return recordings.byAttempt.computeIfAbsent(attemptId, ignored -> new HashSet<>());
    }

    private static @Nullable Recordings recordings() {
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations())
            if (synchronization instanceof Recordings recordings) return recordings;
        return null;
    }

    private static final class Recordings implements TransactionSynchronization {
        private final Map<UUID, Set<Recorded>> byAttempt = new HashMap<>();
    }

    private record Recorded(
            BasisKind kind, String refId, @Nullable String refRevision) {}
}
