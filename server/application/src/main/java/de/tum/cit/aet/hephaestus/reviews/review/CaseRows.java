package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Capture;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Dependencies;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseRepository.CaptureRow;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseRepository.Details;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseRepository.Owner;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Saved cases with their recorded dependencies as values. The access of a case is decided by {@link CaseAccess}. */
@Component
@Slf4j
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class CaseRows {
    private final SavedCaseRepository store;
    private final JsonMapper json;
    private final OwnerScope owners;
    private final Optional<CalibrationCleanup> cleanup;

    void insert(Capture c, @Nullable String note) {
        store.insertCapture(
                new CaptureRow(
                        c.id(),
                        c.workspace(),
                        c.account(),
                        c.item(),
                        c.version(),
                        c.capturedAt(),
                        c.expiresAt(),
                        c.digest(),
                        json.writeValueAsString(c.dependencies())),
                text(note));
    }

    record Material(ItemSnapshot snapshot, Set<SourceKind> sources, JsonNode pin) {}

    void attach(Capture c, Material data) {
        if (store.attach(c.workspace(), c.account(), c.id(), json.writeValueAsString(data)) != 1)
            throw CaseHold.unknown();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Material> material(Capture c) {
        owners.ofJob(c.account());
        return store.material(c.workspace(), c.account(), c.id()).map(raw -> json.readValue(raw, Material.class));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<String> expected(Capture c, Instant at) {
        owners.ofJob(c.account());
        return store.expected(c.workspace(), c.account(), c.id(), at);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<String> currentExpected(Capture c) {
        owners.ofJob(c.account());
        return store.currentExpected(c.workspace(), c.account(), c.id());
    }

    record Listed(
            UUID id,
            Instant capturedAt,
            Details details,
            @Nullable Capture data) {
        SavedCaseDTO dto(ProviderReference reference) {
            return shown(Objects.requireNonNull(data), details, reference);
        }
    }

    private static SavedCaseDTO shown(Capture capture, Details details, ProviderReference reference) {
        return new SavedCaseDTO(
                capture.id(),
                Long.toString(capture.item()),
                reference,
                capture.version(),
                capture.capturedAt(),
                capture.expiresAt(),
                capture.dependencies().limitations(),
                details.note(),
                details.noteEditedAt(),
                details.expectedOutcome() == null
                        ? null
                        : new SavedCaseDTO.ExpectedAnswerDTO(
                                ResultOutcome.valueOf(details.expectedOutcome()),
                                capture.account(),
                                Objects.requireNonNull(details.expectedAt()),
                                Objects.requireNonNull(details.expectedAt()).toString()));
    }

    private static @Nullable String text(@Nullable String note) {
        return note == null || note.isBlank() ? null : note;
    }

    void editNote(Capture c, String note) {
        store.updateNote(c.workspace(), c.account(), c.id(), text(note));
    }

    void editExpected(Capture c, @Nullable ResultOutcome outcome) {
        store.updateExpected(c.workspace(), c.account(), c.id(), outcome == null ? null : outcome.name());
    }

    /** The case with its note and expected answer, as only its owner sees it. */
    Optional<Listed> saved(Capture capture) {
        return store.findDetails(capture.workspace(), capture.account(), capture.id())
                .map(details -> new Listed(capture.id(), capture.capturedAt(), details, capture));
    }

    private Capture capture(CaptureRow row) {
        return new Capture(
                row.id(),
                row.workspaceId(),
                row.accountId(),
                row.itemId(),
                row.itemVersion(),
                row.capturedAt(),
                row.expiresAt(),
                row.digest(),
                json.readValue(row.dependencies(), Dependencies.class));
    }

    Optional<Capture> find(long workspace, long owner, UUID id) {
        return store.findCapture(workspace, owner, id).map(this::readable);
    }

    // The transaction of a trial's caller can belong to the workspace. The case belongs to a person.
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Capture> findForTrial(long workspace, long owner, UUID id) {
        owners.ofJob(owner);
        return find(workspace, owner, id);
    }

    List<Listed> list(long workspace, long owner, @Nullable TimeUuidCursor cursor, int limit) {
        return store
                .findPage(
                        workspace,
                        owner,
                        cursor == null ? null : cursor.at(),
                        cursor == null ? null : cursor.id(),
                        limit)
                .stream()
                .map(row -> new Listed(row.id(), row.capturedAt(), row.details(), readable(row.capture())))
                .toList();
    }

    private @Nullable Capture readable(CaptureRow row) {
        try {
            return capture(row);
        } catch (JacksonException invalid) {
            log.warn("case.read: cannot read saved capture {}", row.id());
            return null;
        }
    }

    List<Owner> owners() {
        return store.findOwners();
    }

    boolean expired(long workspace, long owner, UUID id, Instant now, Instant cutoff) {
        return store.existsExpired(workspace, owner, id, now, cutoff);
    }

    /** SET NULL updates these same trials. As for source erasure, take their locks before the capture. */
    boolean delete(long workspace, long owner, UUID capture) {
        store.lockTrials(workspace, owner, capture);
        cleanup.ifPresent(c -> c.capture(workspace, owner, capture));
        return store.deleteCapture(workspace, owner, capture) == 1;
    }

    List<UUID> captureIds(long workspace, long owner) {
        return store.findCaptureIds(workspace, owner);
    }

    Optional<Capture> findCapture(long workspace, long owner, UUID id) {
        return store.findCapture(workspace, owner, id).map(this::capture);
    }
}
