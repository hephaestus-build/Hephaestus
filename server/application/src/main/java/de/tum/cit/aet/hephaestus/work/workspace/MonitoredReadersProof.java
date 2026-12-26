package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofState;
import de.tum.cit.aet.hephaestus.workspaces.spi.VisibilityClass;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The proof of who can see one monitored repository, and what decides whether a sync must still renew it. */
public record MonitoredReadersProof(
        WorkspaceStatus workspaceStatus,
        String accountLogin,
        String nameWithOwner,
        VisibilityClass visibilityClass,
        ProofState proofState,
        ProofReason proofReason,
        @Nullable Instant proofChangedAt,
        @Nullable Instant readersSyncedAt) {

    /**
     * Whether the proof waits for a sync. A failed proof can require repair or a later availability check. An unrenewed
     * proof waits as much as a pending one: once its age passes the maximum, readers treat it as unproven.
     */
    boolean isWaiting() {
        return workspaceStatus == WorkspaceStatus.ACTIVE && proofState != ProofState.FAILED;
    }

    /** A proven proof waits since the provider read that last renewed it, any other one since it last changed. */
    @Nullable
    Instant waitingSince() {
        return proofState == ProofState.PROVEN ? readersSyncedAt : proofChangedAt;
    }
}
