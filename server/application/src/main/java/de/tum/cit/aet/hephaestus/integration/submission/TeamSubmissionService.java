package de.tum.cit.aet.hephaestus.integration.submission;

import static de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException.Reason.BUSY;
import static de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException.Reason.ITEM_UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException.Reason.REQUEST_KEY_REUSED;
import static de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException.Reason.RETENTION_ENDED;
import static de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException.Reason.UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException.Reason.UNSUPPORTED_KIND;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.integration.submission.SubmittedDraftReader.Reading;
import de.tum.cit.aet.hephaestus.integration.submission.TeamSubmissionRepository.StoredVersion;
import de.tum.cit.aet.hephaestus.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Stores the work that a project team submits as immutable versions (ADR 0165).
 *
 * <p>A submission locks, in this order: the person-data copy fence, the workspace, the account, the team's key, the
 * member row, the team, the workspace's work ends (shared), the team's submissions, the item and its versions. Only the
 * first wait has no bound, and it holds nothing. An erasure, a leave and a removal that run beside a submission then
 * wait for it and end what it stored, or came first and refuse it.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamSubmissionService implements TeamSubmissions {

    private static final Logger log = LoggerFactory.getLogger(TeamSubmissionService.class);

    /**
     * The latest date a version keeps its content, counted from its submission. The workspace's default project end and the
     * team project's own end end it earlier ({@link TeamWorkRetentionService}); without either, this ceiling holds.
     */
    static final int RETENTION_DAYS = 365;

    /** The one snapshot of a version: the work that the tool captured. */
    private static final String SNAPSHOT_KEY = "main";

    private static final String MEDIA_TYPE = "application/json";

    /** Lock timeout and deadlock: the statement lost to another writer, and the same request can pass later. */
    private static final Set<String> LOST_TO_A_WRITER = Set.of("55P03", "40P01");

    private final SubmittedDraftReader reader;
    private final TeamSubmissionRepository store;
    private final WorkspaceQueries workspaces;
    private final WorkspaceLocks workspaceLocks;
    private final PersonDataCopyFence copies;
    private final PersonDataWriteFence writes;
    private final ProjectTeams teams;
    private final AccountDirectory accounts;
    private final ItemIndexService itemIndex;
    private final ObjectMapper mapper;
    private final TeamWorkRetentionService retention;
    private final TeamItemAttribution attribution;

    private record NewElement(
            String elementId,
            String kind,
            String label,
            @Nullable String parentElementId,
            String text,
            int firstLine,
            int lastLine) {}

    @Override
    @Transactional(readOnly = true)
    public boolean admits(Sender sender) {
        return currentMember(sender);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> items(Sender sender) {
        return readableItems(sender);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> itemsWithSource(Sender sender, UUID sourceKey) {
        var items = readableItems(sender);
        if (items.isEmpty()) return List.of();
        var holding = Set.copyOf(store.findItemIdsWithSource(sender.workspaceId(), sender.teamId(), sourceKey));
        return items.stream().filter(item -> holding.contains(item.itemId())).toList();
    }

    /** The items that {@link #items} lists, in the caller's transaction. */
    private List<Item> readableItems(Sender sender) {
        requireCurrentMember(sender);
        var rows = store.findItems(sender.workspaceId(), sender.teamId());
        var attributionRead = attribution.check(
                sender.workspaceId(),
                rows.stream().map(TeamSubmissionRepository.ItemRow::itemId).toList());
        var readable = rows.stream()
                .filter(row -> attributionRead.allows(sender.workspaceId(), row.itemId()))
                .toList();
        if (readable.isEmpty()) return List.of();
        // A selected version can end before attribution finishes, including while a restriction still holds.
        var available = Set.copyOf(store.findAvailableVersionIds(
                sender.workspaceId(),
                sender.teamId(),
                readable.stream()
                        .map(TeamSubmissionRepository.ItemRow::versionId)
                        .toList()));
        return readable.stream()
                .filter(row -> available.contains(row.versionId()))
                .map(row -> new Item(
                        row.itemId(),
                        new ItemKind(row.kind()),
                        row.title(),
                        row.versionId(),
                        row.sequence(),
                        row.submittedAt()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Preview preview(Sender sender, Draft draft) {
        requireCurrentMember(sender);
        var reading = reader.read(draft);
        @Nullable Long itemId = draft.itemId();
        if (itemId != null) {
            requireKind(store.findStandingKind(sender.workspaceId(), sender.teamId(), itemId), draft.kind());
        }
        return new Preview(
                reading.title(), reading.note(), reading.liveLink(), reading.elements(), reading.limitations());
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Submitted submit(Sender sender, CaptureRoute route, Draft draft, UUID requestKey) {
        try {
            holdCurrentMember(sender);
            @Nullable Instant keepUntil = retention.holdKeepUntilForSubmit(sender.workspaceId(), sender.teamId());
            var reading = reader.read(draft);
            return store(sender, route, draft, reading, requestKey, keepUntil);
        } catch (RuntimeException failure) {
            if (lostToAnotherWriter(failure)) throw new TeamSubmissionRefusedException(BUSY, failure);
            throw failure;
        }
    }

    private Submitted store(
            Sender sender,
            CaptureRoute route,
            Draft draft,
            Reading reading,
            UUID requestKey,
            @Nullable Instant keepUntil) {
        long workspaceId = sender.workspaceId();
        var document = draft.document();
        var digest = sha256(document);
        store.lockTeamSubmissions(workspaceId, sender.teamId());

        var made = store.lockByRequestKey(workspaceId, sender.teamId(), requestKey);
        if (!made.isEmpty()) {
            var version = store.findVersion(workspaceId, made.getFirst(), SNAPSHOT_KEY);
            if (!madeFrom(version, sender, draft, reading, digest))
                throw new TeamSubmissionRefusedException(REQUEST_KEY_REUSED);
            return existing(version);
        }

        long itemId;
        int sequence = 1;
        @Nullable Long named = draft.itemId();
        if (named == null) {
            itemId = store.insertItem(workspaceId, sender.teamId(), draft.kind().value());
            // Reviews and their observations name the item through this record (ADR 0167).
            itemIndex.upsert(new ItemRegistration(workspaceId, draft.kind(), itemId, null, null));
        } else {
            itemId = named;
            requireKind(store.lockStandingKind(workspaceId, sender.teamId(), itemId), draft.kind());
            var newest =
                    store.lockNewest(workspaceId, itemId).map(id -> store.findVersion(workspaceId, id, SNAPSHOT_KEY));
            if (newest.isPresent()) {
                var head = newest.get();
                // The same document as the newest version is that version, whatever source key it carries: the
                // answer names the version's own key. An older one again is a new revision.
                if (head.available() && digest.equals(head.contentSha256())) return existing(head);
                sequence = head.sequence() + 1;
            }
        }

        var versionId = UUID.randomUUID();
        var times = store.insertVersion(new TeamSubmissionRepository.NewVersion(
                        versionId,
                        workspaceId,
                        itemId,
                        sequence,
                        sender.accountId(),
                        requestKey,
                        RETENTION_DAYS,
                        keepUntil,
                        reading.title()))
                // The workspace's or the team project's end has passed by more than the keep period: no new work.
                .orElseThrow(() -> new TeamSubmissionRefusedException(RETENTION_ENDED));
        var snapshotId = UUID.randomUUID();
        @Nullable URI liveLink = reading.liveLink();
        store.insertSnapshot(new TeamSubmissionRepository.NewSnapshot(
                snapshotId,
                workspaceId,
                versionId,
                SNAPSHOT_KEY,
                entryRoute(route).name(),
                document,
                MEDIA_TYPE,
                digest,
                reading.normalizerId(),
                reading.normalizerVersion(),
                liveLink == null ? null : liveLink.toString(),
                draft.sourceKey(),
                mapper.writeValueAsString(reading.limitations())));
        store.insertElements(workspaceId, snapshotId, mapper.writeValueAsString(rows(reading)));
        @Nullable Note note = reading.note();
        if (note != null) store.insertContext(workspaceId, versionId, note.text(), note.sharedWithReview());
        log.info(
                "team.submission: stored a version: workspaceId={}, teamItemId={}, versionId={}, sequence={}",
                workspaceId,
                itemId,
                versionId,
                sequence);
        return new Submitted(
                itemId, versionId, sequence, true, times.submittedAt(), times.expiresAt(), draft.sourceKey());
    }

    /** The receiving-team authority and the settings, for a read. */
    private void requireCurrentMember(Sender sender) {
        if (!currentMember(sender)) throw new TeamSubmissionRefusedException(UNAVAILABLE);
    }

    private boolean currentMember(Sender sender) {
        return teamMentorOn(sender.workspaceId())
                && accounts.find(sender.accountId())
                        .filter(AccountDirectory.AccountView::active)
                        .isPresent()
                && teams.isCurrentMember(sender.workspaceId(), sender.teamId(), sender.accountId());
    }

    /**
     * The same, held until the transaction ends. The copy fence comes first, so an erasure waits for what is stored
     * here. The settings are read after the workspace lock.
     */
    private void holdCurrentMember(Sender sender) {
        copies.holdForCapture();
        if (!workspaceLocks.holdActive(sender.workspaceId())
                || !teamMentorOn(sender.workspaceId())
                || !writes.holdForAccountRecordWrite(sender.accountId())
                || !teams.lockCurrentMember(sender.workspaceId(), sender.teamId(), sender.accountId()))
            throw new TeamSubmissionRefusedException(UNAVAILABLE);
    }

    private boolean teamMentorOn(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .filter(workspace -> workspace.active() && workspace.features().teamMentorEnabled())
                .isPresent();
    }

    private static void requireKind(Optional<String> stored, ItemKind kind) {
        var found = stored.orElseThrow(() -> new TeamSubmissionRefusedException(ITEM_UNAVAILABLE));
        if (!found.equals(kind.value())) throw new TeamSubmissionRefusedException(UNSUPPORTED_KIND);
    }

    /** Whether the version holds exactly this draft of this sender. An ended version holds nothing to compare. */
    private static boolean madeFrom(StoredVersion version, Sender sender, Draft draft, Reading reading, String digest) {
        @Nullable URI liveLink = reading.liveLink();
        @Nullable Note note = reading.note();
        @Nullable
        Note stored = version.noteText() == null
                ? null
                : new Note(version.noteText(), Boolean.TRUE.equals(version.noteShared()));
        return version.available()
                && Objects.equals(version.submittedBy(), sender.accountId())
                && (draft.itemId() == null || draft.itemId() == version.itemId())
                && version.kind().equals(draft.kind().value())
                && digest.equals(version.contentSha256())
                && Objects.equals(version.title(), reading.title())
                && Objects.equals(version.liveLink(), liveLink == null ? null : liveLink.toString())
                && Objects.equals(stored, note);
    }

    private static Submitted existing(StoredVersion version) {
        return new Submitted(
                version.itemId(),
                version.versionId(),
                version.sequence(),
                false,
                version.submittedAt(),
                version.expiresAt(),
                version.sourceKey());
    }

    /** The elements with the lines that each takes in the snapshot's text, in the order of the index. */
    private static List<NewElement> rows(Reading reading) {
        var rows = new ArrayList<NewElement>(reading.elements().size());
        int line = 1;
        for (var element : reading.elements()) {
            int last = line + element.text().size() - 1;
            rows.add(new NewElement(
                    element.id(),
                    element.kind(),
                    element.label(),
                    element.parentId(),
                    String.join("\n", element.text()),
                    line,
                    last));
            line = last + 1;
        }
        return rows;
    }

    private static TeamEntryRoute entryRoute(CaptureRoute route) {
        return switch (route) {
            case PLUGIN_CAPTURE -> TeamEntryRoute.PLUGIN_CAPTURE;
            case EDITOR_CAPTURE -> TeamEntryRoute.EDITOR_CAPTURE;
        };
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is a required JDK algorithm", e);
        }
    }

    private static boolean lostToAnotherWriter(RuntimeException failure) {
        return failure instanceof PessimisticLockingFailureException
                || (NestedExceptionUtils.getMostSpecificCause(failure) instanceof SQLException cause
                        && LOST_TO_A_WRITER.contains(cause.getSQLState()));
    }
}
