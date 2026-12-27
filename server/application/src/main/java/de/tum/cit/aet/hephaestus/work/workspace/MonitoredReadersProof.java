package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofState;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The proof of who can see one monitored repository, and what decides whether a sync must still renew it. A native query
 * fills it, which gives the name of an enum value and not the value.
 */
public record MonitoredReadersProof(
        String workspaceStatus,
        String accountLogin,
        String nameWithOwner,
        String visibilityClass,
        String proofState,
        String proofReason,
        @Nullable Instant proofChangedAt,
        @Nullable Instant readersSyncedAt) {

    /**
     * Whether the proof waits for a sync. A failed proof can require repair or a later availability check. An unrenewed
     * proof waits as much as a pending one: once its age passes the maximum, readers treat it as unproven.
     */
    boolean isWaiting() {
        return WorkspaceStatus.ACTIVE.name().equals(workspaceStatus)
                && !ProofState.FAILED.name().equals(proofState);
    }

    /** A proven proof waits since the provider read that last renewed it, any other one since it last changed. */
    @Nullable
    Instant waitingSince() {
        return ProofState.PROVEN.name().equals(proofState) ? readersSyncedAt : proofChangedAt;
    }
}
