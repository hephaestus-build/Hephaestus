package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Materialises a pinned worktree and sanitized Git history without exposing the host clone or its
 * credentials. Excluded worktree entries make the reported capture partial.
 */
@Component
@ConditionalOnServerRole
@Order(1_000)
@RequiredArgsConstructor
public class RepositoryTreeContentSource {

    public static final SourceKind KIND = new SourceKind("scm.repository.tree");

    private final GitRepositoryManager gitRepositoryManager;
    private final GitTreeSnapshots gitTreeSnapshots;
    private final ReviewRepositoryPreparer repositoryPreparer;
    private final PersonDataCopyRecorder personCopies;

    /** Whether a capture of these sources reads the clone, for the tree at the reviewed head. */
    public static boolean readsClone(Set<SourceKind> selectedKinds) {
        return selectedKinds.contains(KIND);
    }

    public CaptureContribution prepare(ScmCaptureContext request) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A reviewed repository tree prepares only outside a database transaction");
        if (!gitRepositoryManager.isEnabled())
            return absent(new SourceCaptureState.NotCollected(SourceAbsenceReason.DISABLED));
        if (!request.pullRequest())
            throw new IllegalStateException("Repository-tree capture requires a pull request review");
        var prepared = request.preparation().prepare(repositoryPreparer, request);
        var unavailable = request.preparation().unavailableReason();
        if (unavailable != null) return CaptureContribution.unavailable(Set.of(KIND), unavailable);
        var range = Objects.requireNonNull(prepared);
        personCopies.recordRepository(range.key().repositoryId());
        GitTreeSnapshots.GitTreeSnapshot snapshot = snapshot(range);
        try {
            if (!range.head().equals(snapshot.commitSha()))
                throw new ItemCaptureException(
                        ItemCaptureCode.VERSION_UNAVAILABLE, "Prepared tree has a different head");
            Map<String, Path> onDisk = Map.of(
                    "repos/reviewed/.git/HEAD", snapshot.stagingDir().resolve(".git/HEAD"),
                    "repos/reviewed/.git/hephaestus-captured-refs",
                            snapshot.stagingDir().resolve(".git/hephaestus-captured-refs"));
            SourceCompleteness completeness =
                    snapshot.complete() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL;
            var identity = GitTreeSnapshots.treeIdentity(
                    snapshot.commitSha(), Objects.requireNonNull(request.work().base()));
            var citable = ScmCitableTexts.tree(snapshot.stagingDir(), snapshot.commitSha());
            return new CaptureContribution(
                    Map.of(),
                    Map.of(KIND, completeness),
                    Map.of(KIND, identity),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    onDisk,
                    snapshot,
                    snapshot.limitations().isEmpty() ? Map.of() : Map.of(KIND, List.copyOf(snapshot.limitations())),
                    List.of(new EvidenceDirectory(
                            "repos/reviewed/",
                            snapshot.stagingDir(),
                            new CheckoutKey(
                                    range.key().repositoryId(),
                                    snapshot.commitSha(),
                                    snapshot.treeSha(),
                                    request.work().number(),
                                    null,
                                    Objects.requireNonNull(
                                            request.pinned().item().connectionId())))),
                    List.of(),
                    citable);
        } catch (RuntimeException | Error failure) {
            release(snapshot, failure);
            throw failure;
        }
    }

    @SuppressWarnings("ReferenceEquality") // Throwable rejects suppression of the same exception instance.
    private static void release(GitTreeSnapshots.GitTreeSnapshot snapshot, Throwable failure) {
        try {
            snapshot.close();
        } catch (RuntimeException cleanupFailure) {
            if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
        }
    }

    private static CaptureContribution absent(SourceCaptureState state) {
        return new CaptureContribution(
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(KIND, state),
                Map.of(),
                null,
                Map.of(),
                List.of(),
                List.of(),
                List.of());
    }

    private GitTreeSnapshots.GitTreeSnapshot snapshot(ReviewRepositoryPreparer.PreparedReview range) {
        String commitSha = range.head();
        try {
            return gitTreeSnapshots.readTreeSnapshot(range.key(), commitSha, range.base());
        } catch (GitRepositoryManager.SnapshotTooLargeException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.SOURCE_TOO_LARGE, "Repository tree exceeds the snapshot limit at " + commitSha, e);
        } catch (GitRepositoryManager.GitOperationException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.CAPTURE_FAILED, "Could not capture repository tree at " + commitSha, e);
        }
    }
}
