package de.tum.cit.aet.hephaestus.reviews.context;

import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.directory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Result admission's view of a review attempt's evidence, addressed by the attempt's admission identity or by its job:
 * the copy receipts that it completes, holds, inherits and vouches for, its copy admission and late reads, and the
 * attempt folder that it makes sure exists. The runs that continue an attempt use the same receipts.
 */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "evidence", propagate = false)
public class AttemptCopyReceipts {
    private final EvidenceReceipts receipts;
    private final EvidenceCaptures captures;
    private final JobEvidenceFiles folders;
    private final FabricLayout layout;
    private final ReviewJobRepository jobs;
    private final AgentRunAuthority authority;
    private final ReviewWriteGuard writeGuard;
    private final TransactionTemplate transactions;
    private final PersonAiChoices choices;

    public AttemptCopyReceipts(
            EvidenceReceipts receipts,
            EvidenceCaptures captures,
            JobEvidenceFiles folders,
            FabricLayout layout,
            ReviewJobRepository jobs,
            AgentRunAuthority authority,
            ReviewWriteGuard writeGuard,
            TransactionTemplate transactions,
            PersonAiChoices choices) {
        this.receipts = receipts;
        this.captures = captures;
        this.folders = folders;
        this.layout = layout;
        this.jobs = jobs;
        this.authority = authority;
        this.writeGuard = writeGuard;
        this.transactions = transactions;
        this.choices = choices;
    }

    /**
     * {@link JobEvidenceFiles#ensureAttemptFolder(ReviewJob, Runnable, Consumer)} for the attempt that {@code identity} names, when it is
     * still its job's attempt and not yet admitted. Admission calls it with no transaction or lock held. An admitted
     * attempt reads no folder there: admission removes it once it commits. A review whose submitted version ended gets
     * no folder either, because its seal reads none (ADR 0165).
     */
    public void ensureAttemptFolder(ResultAdmissionService.AdmissionIdentity identity) {
        JobEvidenceFiles.requireNoTransaction();
        Path root = directory(
                layout.jobsRoot(), identity.workspaceId(), identity.jobId(), identity.attempt(), identity.runId());
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        jobs.findByIdAndWorkspaceId(identity.jobId(), identity.workspaceId())
                .filter(job ->
                        directory(layout.jobsRoot(), job).equals(root) && !ResultAdmissionService.isAdmitted(job))
                .filter(job -> !submittedVersionEnded(job.getWorkspaceId(), job.getReviewId()))
                .ifPresent(job -> rebuild(job, identity));
    }

    private void rebuild(ReviewJob job, ResultAdmissionService.AdmissionIdentity identity) {
        try {
            // A rebuild can wait for the folder and then fetch from the provider: it rechecks the run's authority once
            // it holds the folder, before it reads (ADR 0134).
            folders.ensureAttemptFolder(
                    job,
                    () -> authority.require(
                            new AgentRunFence(
                                    identity.runId(), identity.workspaceId(), ReviewRunKind.epoch(identity.attempt())),
                            AuthorityBoundary.CONTEXT_READ),
                    // Published only while the version stands: an end beside it waits for the publication, or came
                    // first and nothing is published.
                    publication -> transactions.executeWithoutResult(status -> {
                        if (!writeGuard.holdsEndedVersion(job.getWorkspaceId(), job.getReviewId())) publication.run();
                    }));
        } catch (CheckoutUnverifiedException failure) {
            // A version that ended during the rebuild can take its recorded files with it. That ends no attempt.
            if (!submittedVersionEnded(job.getWorkspaceId(), job.getReviewId())) throw failure;
        }
    }

    /** Whether the version that a team submitted for the review was withdrawn or has expired. */
    public boolean submittedVersionEnded(long workspaceId, UUID reviewId) {
        return writeGuard.versionEnded(workspaceId, reviewId);
    }

    /** See {@link EvidenceReceipts#completeReceipt}. */
    public Optional<UUID> completeReceipt(ResultAdmissionService.AdmissionIdentity identity) {
        return receipts.completeReceipt(identity.jobId(), identity.workspaceId(), identity.attempt());
    }

    /** Keeps erasure from retiring the bytes during a read that holds no review or job rows. */
    public <T> T readLiveCopy(ReviewJob job, Supplier<T> read) {
        return receipts.withLiveAttempt(job, read);
    }

    /** See {@link EvidenceReceipts#holdCopyAdmission}. */
    public void holdCopyAdmission() {
        receipts.holdCopyAdmission();
    }

    /** See {@link EvidenceReceipts#tryHoldCopyAdmission}. */
    public boolean tryHoldCopyAdmission() {
        return receipts.tryHoldCopyAdmission();
    }

    /** See {@link EvidenceReceipts#vouchesForLiveAttempt}. */
    public boolean vouchesForLiveAttempt(ResultAdmissionService.AdmissionIdentity identity) {
        return receipts.vouchesForLiveAttempt(identity.jobId(), identity.workspaceId(), identity.attempt());
    }

    /** See {@link EvidenceReceipts#vouchesForLiveAttempt}. */
    public boolean vouchesForLiveAttempt(UUID jobId, long workspaceId, int attempt) {
        return receipts.vouchesForLiveAttempt(jobId, workspaceId, attempt);
    }

    /**
     * Whether somebody whose words or changes the latest capture up to {@code attempt} copied refuses AI now. It is asked before
     * each call to a model that reads these words. For a sealed review, {@code attempt} is the one that sealed it.
     */
    public boolean writerRefusesAi(UUID jobId, long workspaceId, int attempt) {
        return choices.anyRefusesAi(receipts.writers(jobId, workspaceId, attempt));
    }

    /** Asks the same and holds each writer's choice until the transaction ends. A choice that is being written refuses the lock. */
    public boolean writerRefusesAiHeld(UUID jobId, long workspaceId, int attempt) {
        return choices.anyRefusesAiHeld(receipts.writers(jobId, workspaceId, attempt));
    }

    /** The same for the captures that the job sealed its results from. */
    public boolean writerRefusesAi(ReviewJob sealed) {
        return writerRefusesAi(sealed.getId(), sealed.getWorkspaceId(), ResultAdmissionService.citationAttempt(sealed));
    }

    /** See {@link EvidenceCaptures#adoptWriters}. */
    public void adoptWriters(ResultAdmissionService.AdmissionIdentity identity, Collection<UUID> savedCopies) {
        captures.adoptWriters(identity.jobId(), identity.workspaceId(), identity.attempt(), savedCopies);
    }

    /** See {@link EvidenceReceipts#vouchesForOriginalCopy}. */
    public boolean vouchesForOriginalCopy(UUID copyId, UUID jobId, long workspaceId, int attempt) {
        return receipts.vouchesForOriginalCopy(copyId, jobId, workspaceId, attempt);
    }

    /** See {@link EvidenceReceipts#originalCopy}. */
    public EvidenceReceipts.OriginalCopy originalCopy(UUID copyId, UUID jobId, long workspaceId, int attempt) {
        return receipts.originalCopy(copyId, jobId, workspaceId, attempt);
    }

    /** See {@link EvidenceReceipts#holdVouchingReceipt}. */
    public boolean holdVouchingReceipt(ResultAdmissionService.AdmissionIdentity identity, UUID copyId) {
        return receipts.holdVouchingReceipt(copyId, identity.jobId(), identity.workspaceId(), identity.attempt());
    }

    /** See {@link EvidenceCaptures#inheritReceipt}. */
    public void inheritPersonCapture(ReviewJob job, UUID originalCopyId, int originalAttempt) {
        captures.inheritReceipt(job, originalCopyId, originalAttempt);
    }

    /** The exact rows a read during runtime returned, by the tables that own them. */
    @NamedInterface(name = "evidence", propagate = false)
    public record LateCopies(List<HistoryCopy> records) {
        public LateCopies {
            records = List.copyOf(records);
        }
    }

    /** See {@link EvidenceCaptures#indexLateRead}. */
    public <T> T indexLateRead(
            ResultAdmissionService.AdmissionIdentity identity, Supplier<T> read, Function<T, LateCopies> copies) {
        return captures.indexLateRead(
                identity.jobId(),
                identity.workspaceId(),
                identity.attempt(),
                read,
                result -> copies.apply(result).records());
    }
}
