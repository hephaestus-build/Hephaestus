package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectObservationStore;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission.ProjectRead;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.RecentWindow;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** A page can advance after its items and the numbers that need another read have committed. */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class GitLabReadProgress {
    private final GitLabProjectAdmission admission;
    private final SyncTargetProvider targets;
    private final OwnerScope owners;
    private final GitLabItemRetryRepository retries;
    private final ProjectObservationStore observations;

    /** A page checkpoint must use the same clock as the job that resumes it. */
    public Instant databaseTime() {
        return observations.databaseTime();
    }

    /** The next holder can skip this page only after all its writes and any retry numbers have committed. */
    @Transactional
    public void checkpoint(ProjectRead listing, SyncCursorKind kind, RecentWindow window) {
        if (admission.hold(listing)) targets.updateRecentWindow(listing.monitorId(), kind, window);
    }

    /**
     * Move the oldest page to the back even if GitLab cannot answer this time.
     *
     * @param attemptedBefore the start of the run, so that a run gets each number once
     */
    @Transactional
    public List<Integer> retryPage(ProjectRead read, SyncCursorKind kind, Instant attemptedBefore, int pageSize) {
        long workspaceId = read.connection().workspaceId();
        owners.ofWorkspaceJob(workspaceId);
        var numbers =
                retries.oldest(workspaceId, read.monitorId(), GitLabItemRetry.Kind.of(kind), attemptedBefore, pageSize);
        if (numbers.isEmpty() || !admission.hold(read)) return List.of();
        retries.attempted(
                workspaceId, read.monitorId(), GitLabItemRetry.Kind.of(kind).name(), numbers);
        return numbers;
    }

    /** The failed item's transaction has rolled back. The caller must not advance if this write fails too. */
    @Transactional
    public void retryLater(ProjectRead read, SyncCursorKind kind, int iid) {
        if (!admission.hold(read))
            throw new ConnectionEndedException(read.connection().workspaceId());
        owners.ofWorkspaceJob(read.connection().workspaceId());
        retries.failed(
                read.connection().workspaceId(),
                read.monitorId(),
                GitLabItemRetry.Kind.of(kind).name(),
                iid);
    }

    @Transactional
    public void resolved(ProjectRead read, SyncCursorKind kind, Collection<Integer> numbers) {
        if (!numbers.isEmpty() && admission.hold(read)) {
            owners.ofWorkspaceJob(read.connection().workspaceId());
            retries.resolved(read.connection().workspaceId(), read.monitorId(), GitLabItemRetry.Kind.of(kind), numbers);
        }
    }

    @Transactional(readOnly = true)
    public long waitingItems(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        return retries.countByWorkspaceId(workspaceId);
    }
}
