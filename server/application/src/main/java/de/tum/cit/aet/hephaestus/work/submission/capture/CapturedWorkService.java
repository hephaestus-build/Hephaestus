package de.tum.cit.aet.hephaestus.work.submission.capture;

import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.BUSY;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.CAPTURE_STORAGE_FULL;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.INVALID_INPUT;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.REQUEST_KEY_REUSED;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.UNSUPPORTED_KIND;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.WORKSPACE_UNAVAILABLE;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.MemberCaptures;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Preview;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedWorkRepository.StoredCapture;
import de.tum.cit.aet.hephaestus.work.submission.document.SubmittedDocuments;
import de.tum.cit.aet.hephaestus.work.submission.document.SubmittedDraftReader;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores the work that one member captures as immutable versions that only this member reads (ADR 0165).
 *
 * <p>A capture locks, in this order: the person-data copy fence, the workspace, the account, the member row, the
 * captured work and its versions. An erasure, a leave and a purge that run beside it then wait for it, or came first
 * and refuse it. The account is locked for update, so two captures of one person never pass the storage limit together,
 * and no capture runs beside a deletion. A deletion takes its locks in the same order.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class CapturedWorkService implements MemberCaptures {
    private static final Logger log = LoggerFactory.getLogger(CapturedWorkService.class);

    private static final ItemKind KIND = new ItemKind(ItemKind.CAPTURED_BOARD);

    /** How much captured content one person may hold, over all workspaces. */
    static final long MAX_STORED_BYTES = 20L * 1024 * 1024;

    private final SubmittedDraftReader reader;
    private final CapturedWorkRepository captures;
    private final CapturedVersionRepository versions;
    private final WorkspaceQueries workspaces;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceMemberships members;
    private final AccountDirectory accounts;
    private final PrivateReviewGate reviews;
    private final PersonDataCopyFence copies;
    private final Removals removals;
    private final OwnerScope owners;
    private final ItemIndexService itemIndex;

    @Override
    @Transactional(readOnly = true)
    public Preview preview(PersonAct act, long workspaceId, Draft draft, CapturedExtent extent) {
        long accountId = requireMember(act, workspaceId);
        reviews.require(workspaceId, accountId);
        var reading = read(draft);
        if (!holdsAlready(workspaceId, accountId, draft, extent)) requireSpace(accountId, draft.document());
        return new Preview(reading.title(), null, null, reading.elements(), reading.limitations());
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Submitted submit(PersonAct act, long workspaceId, Draft draft, CapturedExtent extent, UUID requestKey) {
        try {
            long accountId = holdMember(act, workspaceId);
            reviews.require(workspaceId, accountId);
            return store(workspaceId, accountId, draft, read(draft), extent, requestKey);
        } catch (RuntimeException failure) {
            if (SubmittedDocuments.lostToAnotherWriter(failure))
                throw new TeamSubmissionRefusedException(BUSY, failure);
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
        var sourceKey = Objects.requireNonNull(draft.sourceKey());
        var document = draft.document();
        var digest = SubmittedDocuments.sha256(document);
        captures.insertWork(workspaceId, accountId, KIND.value(), sourceKey);
        // The row can go between the two statements only when the expiry of its last version deletes it: the account's
        // lock keeps the owner's own deletion out.
        long workId = captures.lockWork(workspaceId, accountId, KIND.value(), sourceKey)
                .orElseThrow(() -> new TeamSubmissionRefusedException(BUSY));

        var made = captures.findByRequestKey(workspaceId, accountId, requestKey);
        if (made.isPresent()) {
            var version = made.get();
            if (!version.available()
                    || !version.sourceKey().equals(sourceKey)
                    || !version.contentSha256().equals(digest)
                    || !version.extent().equals(extent.name())
                    || !Objects.equals(version.title(), reading.title()))
                throw new TeamSubmissionRefusedException(REQUEST_KEY_REUSED);
            return existing(version);
        }

        var newest = captures.findNewest(workspaceId, accountId, workId);
        // The same document and extent as the newest version is that version; an older one again is a new version.
        if (newest.isPresent() && holds(newest.get(), digest, extent)) return existing(newest.get());
        requireSpace(accountId, document);
        int sequence = newest.map(StoredCapture::sequence).orElse(0) + 1;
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
                .orElseThrow(() -> new TeamSubmissionRefusedException(REQUEST_KEY_REUSED));
        log.info(
                "captured.submission: stored a version: workspaceId={}, workId={}, versionId={}, sequence={}",
                workspaceId,
                workId,
                versionId,
                sequence);
        return new Submitted(workId, versionId, sequence, true, times.capturedAt(), times.expiresAt(), sourceKey);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> workWithSource(PersonAct act, long workspaceId, UUID sourceKey) {
        long accountId = requireMember(act, workspaceId);
        return captures.findWorkWithSource(workspaceId, accountId, KIND.value(), sourceKey);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Captured> version(PersonAct act, long workspaceId, UUID versionId) {
        long accountId = requireMember(act, workspaceId);
        return captures.findAvailable(workspaceId, accountId, versionId)
                .map(version -> new Captured(
                        version.workId(),
                        version.versionId(),
                        version.title(),
                        version.capturedAt(),
                        version.expiresAt()));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, String> labels(PersonAct act, long workspaceId, UUID versionId, Collection<String> elementIds) {
        long accountId = requireMember(act, workspaceId);
        if (elementIds.isEmpty()) return Map.of();
        var wanted = Set.copyOf(elementIds);
        return captures.findDocument(workspaceId, accountId, versionId).stream()
                .flatMap(stored -> reader.read(CapturedContents.draft(KIND, stored)).elements().stream())
                .filter(element -> wanted.contains(element.id()))
                .collect(Collectors.toUnmodifiableMap(
                        SnapshotIndex.Element::id, SnapshotIndex.Element::label, (first, second) -> first));
    }

    /**
     * It locks each workspace that holds a board of this key, whatever its status, and not the member row, because the
     * person can have left. A purge locks the workspace, the versions and then the account, so the workspaces come
     * before the account here too. The versions are locked before their work, as a purge does. An admission of a review
     * that holds one of the versions ends first, and one that comes later finds none and stores nothing.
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
                throw new TeamSubmissionRefusedException(BUSY);
            // Read again: until the locks were held, a purge could delete a board and a capture could add one.
            var works = worksWithSource(accountId, sourceKey);
            if (!works.stream().allMatch(work -> locked.contains(work.workspaceId())))
                throw new TeamSubmissionRefusedException(BUSY);
            for (var work : works) {
                int deleted = captures.deleteVersions(work.workspaceId(), accountId, work.workId());
                captures.deleteWork(work.workspaceId(), accountId, work.workId());
                log.info(
                        "captured.deletion: its owner deleted a board: workspaceId={}, workId={}, versions={}",
                        work.workspaceId(),
                        work.workId(),
                        deleted);
            }
        } catch (RuntimeException failure) {
            if (SubmittedDocuments.lostToAnotherWriter(failure))
                throw new TeamSubmissionRefusedException(BUSY, failure);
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
        if (!draft.kind().equals(KIND)) throw new TeamSubmissionRefusedException(UNSUPPORTED_KIND);
        if (draft.sourceKey() == null || draft.itemId() != null || draft.note() != null || draft.liveLink() != null)
            throw new TeamSubmissionRefusedException(
                    INVALID_INPUT, "A capture names its source and holds no item, note or link.");
        return reader.read(draft);
    }

    /** Binds the owner and checks the member, for a read. */
    private long requireMember(PersonAct act, long workspaceId) {
        long accountId = owners.fromPrincipal(act);
        boolean member = workspaces
                        .findById(workspaceId)
                        .filter(WorkspaceQueries.ReviewWorkspace::active)
                        .isPresent()
                && accounts.find(accountId)
                        .filter(AccountDirectory.AccountView::active)
                        .isPresent()
                && members.activeRole(workspaceId, accountId).isPresent();
        if (!member) throw new TeamSubmissionRefusedException(WORKSPACE_UNAVAILABLE);
        return accountId;
    }

    /**
     * The same, held until the transaction ends. The copy fence comes first, so an erasure waits for what is stored.
     */
    private long holdMember(PersonAct act, long workspaceId) {
        copies.holdForCapture();
        long accountId = owners.fromPrincipal(act);
        if (!workspaceLocks.holdActive(workspaceId)
                || !removals.holdForAccount(accountId, Removals.AccountWrite.RECORD_UPDATE)
                || !workspaceLocks.holdMember(workspaceId, accountId))
            throw new TeamSubmissionRefusedException(WORKSPACE_UNAVAILABLE);
        return accountId;
    }

    private void requireSpace(long accountId, byte[] document) {
        long held = versions.findHeldBy(accountId).stream()
                .mapToLong(CapturedVersionRepository.Held::contentBytes)
                .sum();
        if (held + document.length > MAX_STORED_BYTES) throw new TeamSubmissionRefusedException(CAPTURE_STORAGE_FULL);
    }

    /** Whether a submission of the draft would answer the newest version of its work, and so needs no space. */
    private boolean holdsAlready(long workspaceId, long accountId, Draft draft, CapturedExtent extent) {
        return captures.findWorkWithSource(
                        workspaceId, accountId, KIND.value(), Objects.requireNonNull(draft.sourceKey()))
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
        return new Submitted(
                version.workId(),
                version.versionId(),
                version.sequence(),
                false,
                version.capturedAt(),
                version.expiresAt(),
                version.sourceKey());
    }
}
