package de.tum.cit.aet.hephaestus.work.submission.capture;

import static de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException.Reason.BUSY;
import static de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException.Reason.CAPTURE_STORAGE_FULL;
import static de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException.Reason.REQUEST_KEY_REUSED;
import static de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException.Reason.UNSUPPORTED_KIND;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedWorkRepository.StoredCapture;
import de.tum.cit.aet.hephaestus.work.submission.document.SubmittedDocuments;
import de.tum.cit.aet.hephaestus.work.submission.document.SubmittedDraftReader;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores a board that a member sends as an immutable version of that member (ADR 0165). Everybody who opened the board
 * has its key, and the key finds its reviews; the document itself goes only to its sender's export.
 *
 * <p>A capture locks, in this order: the person-data copy fence, the workspace, the account, the member row, the
 * captured work and its versions. An erasure, a leave and a purge that run beside it then wait for it, or came first
 * and refuse it. The account is locked for update, so two captures of one person never pass the storage limit together,
 * and no capture runs beside a deletion. A deletion takes its locks in the same order.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class CapturedWorkService implements BoardCaptures {
    private static final Logger log = LoggerFactory.getLogger(CapturedWorkService.class);

    private static final ItemKind KIND = new ItemKind(ItemKind.CAPTURED_BOARD);

    /** How much captured content one person may hold, over all workspaces. */
    static final long MAX_STORED_BYTES = 20L * 1024 * 1024;

    private final SubmittedDraftReader reader;
    private final CapturedWorkRepository captures;
    private final CapturedVersionRepository versions;
    private final CapturedVersionFacts facts;
    private final WorkspaceLocks workspaceLocks;
    private final CapturingMembers members;
    private final BoardReviewGate reviews;
    private final PersonDataCopyFence copies;
    private final Removals removals;
    private final OwnerScope owners;
    private final ItemIndexService itemIndex;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional(readOnly = true)
    public Preview preview(PersonAct act, long workspaceId, Draft draft, CapturedExtent extent) {
        long accountId = members.require(act, workspaceId);
        reviews.require(workspaceId, accountId);
        var reading = read(draft);
        if (!holdsAlready(workspaceId, accountId, draft, extent)) requireSpace(accountId, draft.document());
        return new Preview(reading.title(), reading.elements(), reading.limitations());
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Submitted submit(PersonAct act, long workspaceId, Draft draft, CapturedExtent extent, UUID requestKey) {
        try {
            long accountId = members.hold(act, workspaceId);
            reviews.require(workspaceId, accountId);
            return store(workspaceId, accountId, draft, read(draft), extent, requestKey);
        } catch (RuntimeException failure) {
            if (SubmittedDocuments.lostToAnotherWriter(failure)) throw new CaptureRefusedException(BUSY, failure);
            throw failure;
        }
    }

    private Submitted store(
            long workspaceId,
            long accountId,
            Draft draft,
            SubmittedDraftReader.Reading reading,
            CapturedExtent extent,
            UUID requestKey) {
        var sourceKey = draft.boardKey();
        var document = draft.document();
        var digest = SubmittedDocuments.sha256(document);
        captures.insertWork(workspaceId, KIND.value(), sourceKey);
        // The row can go between the two statements: the expiry job deletes a board without a version.
        long workId = captures.lockWork(workspaceId, KIND.value(), sourceKey)
                .orElseThrow(() -> new CaptureRefusedException(BUSY));

        var made = captures.findByRequestKey(workspaceId, accountId, requestKey);
        if (made.isPresent()) {
            var version = made.get();
            if (!version.available()
                    || !version.sourceKey().equals(sourceKey)
                    || !version.contentSha256().equals(digest)
                    || !version.extent().equals(extent.name())
                    || !Objects.equals(version.title(), reading.title()))
                throw new CaptureRefusedException(REQUEST_KEY_REUSED);
            return existing(version);
        }

        var newest = captures.findNewest(workspaceId, accountId, workId);
        // The same document and extent as the newest version is that version; an older one again is a new version.
        if (newest.isPresent() && holds(newest.get(), digest, extent)) return existing(newest.get());
        requireSpace(accountId, document);
        // The members of a workspace number the versions of one board together.
        int sequence = facts.ofWorks(workspaceId, List.of(workId)).stream()
                        .mapToInt(CapturedVersionFacts.Fact::sequence)
                        .max()
                        .orElse(0)
                + 1;
        // Reviews and their observations name the work through this record (ADR 0167).
        itemIndex.upsert(new ItemRegistration(workspaceId, KIND, workId, null, null));

        var versionId = UUID.randomUUID();
        var times = captures.insertVersion(new CapturedWorkRepository.NewCapture(
                        versionId,
                        workspaceId,
                        accountId,
                        workId,
                        sequence,
                        requestKey,
                        reading.title(),
                        document,
                        digest,
                        reading.normalizerId(),
                        reading.normalizerVersion(),
                        extent.name(),
                        SubmittedDocuments.CAPTURE_RETENTION_DAYS))
                // A capture of another source took the request key beside this one.
                .orElseThrow(() -> new CaptureRefusedException(REQUEST_KEY_REUSED));
        log.info(
                "captured.submission: stored a version: workspaceId={}, workId={}, versionId={}, sequence={}",
                workspaceId,
                workId,
                versionId,
                sequence);
        return new Submitted(versionId, true, times.capturedAt(), times.expiresAt());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> boardWithKey(PersonAct act, long workspaceId, UUID boardKey) {
        members.requireMember(act, workspaceId);
        return captures.findWork(workspaceId, KIND.value(), boardKey);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Captured> version(PersonAct act, long workspaceId, UUID versionId) {
        long accountId = members.require(act, workspaceId);
        return captures.findAvailable(workspaceId, accountId, versionId)
                .map(version -> new Captured(version.workId(), version.versionId(), version.capturedAt()));
    }

    /**
     * It locks each workspace that holds a board of this key, whatever its status, and not the member row, because the
     * person can have left. A purge locks the workspace, the versions and then the account, so the workspaces come
     * before the account here too. An admission of a review that holds one of the versions ends first, and one that comes
     * later finds none and stores nothing. The expiry job deletes a board that is left without a version.
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(PersonAct act, UUID sourceKey) {
        try {
            copies.holdForCapture();
            long accountId = owners.fromPrincipal(act);
            var locked = worksWithSource(accountId, sourceKey).stream()
                    .map(Work::workspaceId)
                    .collect(Collectors.toSet());
            workspaceLocks.holdForErasure(locked);
            // An erasure that came first deletes the work itself.
            if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD_UPDATE))
                throw new CaptureRefusedException(BUSY);
            // Read again: until the locks were held, a purge could delete a board and a capture could add one.
            var works = worksWithSource(accountId, sourceKey);
            if (!works.stream().allMatch(work -> locked.contains(work.workspaceId())))
                throw new CaptureRefusedException(BUSY);
            for (var work : works) {
                var dependency = SourceDependencies.boardSender(work.workspaceId(), work.workId(), accountId);
                events.publishEvent(new SourceErased(work.workspaceId(), dependency));
                int deleted = captures.deleteVersions(work.workspaceId(), accountId, work.workId());
                log.info(
                        "captured.deletion: its sender deleted a board: workspaceId={}, workId={}, versions={}",
                        work.workspaceId(),
                        work.workId(),
                        deleted);
            }
        } catch (RuntimeException failure) {
            if (SubmittedDocuments.lostToAnotherWriter(failure)) throw new CaptureRefusedException(BUSY, failure);
            throw failure;
        }
    }

    private record Work(long workspaceId, long workId) {}

    private List<Work> worksWithSource(long accountId, UUID sourceKey) {
        return versions.findHeldBy(accountId).stream()
                .filter(held -> held.sourceKey().equals(sourceKey))
                .map(held -> new Work(held.workspaceId(), held.workId()))
                .distinct()
                .sorted(Comparator.comparingLong(Work::workspaceId).thenComparingLong(Work::workId))
                .toList();
    }

    private SubmittedDraftReader.Reading read(Draft draft) {
        if (!draft.kind().equals(KIND)) throw new CaptureRefusedException(UNSUPPORTED_KIND);
        return reader.read(draft);
    }

    private void requireSpace(long accountId, byte[] document) {
        long held = versions.findHeldBy(accountId).stream()
                .mapToLong(CapturedVersionRepository.Held::contentBytes)
                .sum();
        if (held + document.length > MAX_STORED_BYTES) throw new CaptureRefusedException(CAPTURE_STORAGE_FULL);
    }

    /** Whether a submission of the draft would answer the newest version of its work, and so needs no space. */
    private boolean holdsAlready(long workspaceId, long accountId, Draft draft, CapturedExtent extent) {
        return captures.findWork(workspaceId, KIND.value(), draft.boardKey())
                .flatMap(workId -> captures.findNewest(workspaceId, accountId, workId))
                .filter(newest -> holds(newest, SubmittedDocuments.sha256(draft.document()), extent))
                .isPresent();
    }

    private static boolean holds(StoredCapture version, String digest, CapturedExtent extent) {
        return version.available()
                && version.contentSha256().equals(digest)
                && version.extent().equals(extent.name());
    }

    private static Submitted existing(StoredCapture version) {
        return new Submitted(version.versionId(), false, version.capturedAt(), version.expiresAt());
    }
}
