package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.Dependencies;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.SavedCase;
import de.tum.cit.aet.hephaestus.evaluation.cases.SavedCaseRepository.CaseRow;
import de.tum.cit.aet.hephaestus.evaluation.cases.SavedCaseRepository.Details;
import de.tum.cit.aet.hephaestus.evaluation.cases.SavedCaseRepository.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.reviews.runs.CaseHold;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseTrials;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialCases;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialCases.Material;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Saved cases with their recorded dependencies as values. The access of a case is decided by {@link CaseAccess}. */
@Component
@Slf4j
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class CaseRows {
    private final SavedCaseRepository store;
    private final SavedCaseTrials trials;
    private final Retention retention;
    private final JsonMapper json;
    private final OwnerScope owners;
    private final Optional<CalibrationCleanup> cleanup;

    void insert(SavedCase c, @Nullable String note) {
        store.insertCase(
                new CaseRow(
                        c.id(),
                        c.workspace(),
                        c.account(),
                        c.item(),
                        c.version(),
                        c.capturedAt(),
                        json.writeValueAsString(c.dependencies())),
                text(note));
    }

    void attach(SavedCase c, Material data) {
        if (store.attach(c.workspace(), c.account(), c.id(), json.writeValueAsString(data)) != 1)
            throw CaseHold.unknown();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Material> material(TrialCases.SavedCase c) {
        owners.ofJob(c.account());
        return store.material(c.workspace(), c.account(), c.id()).map(raw -> json.readValue(raw, Material.class));
    }

    record Listed(
            UUID id,
            Instant capturedAt,
            Details details,
            @Nullable SavedCase data) {
        SavedCaseDTO dto(ProviderReference reference) {
            return shown(Objects.requireNonNull(data), details, reference);
        }
    }

    private static SavedCaseDTO shown(SavedCase savedCase, Details details, ProviderReference reference) {
        return new SavedCaseDTO(
                savedCase.id(),
                Long.toString(savedCase.item()),
                reference,
                savedCase.version(),
                savedCase.capturedAt(),
                savedCase.expiresAt(),
                savedCase.dependencies().limitations(),
                details.note(),
                details.noteEditedAt());
    }

    private static @Nullable String text(@Nullable String note) {
        return note == null || note.isBlank() ? null : note;
    }

    void editNote(SavedCase c, String note) {
        store.updateNote(c.workspace(), c.account(), c.id(), text(note));
    }

    /** The case with its note, as only its owner sees it. */
    Optional<Listed> saved(SavedCase savedCase) {
        return store.findDetails(savedCase.workspace(), savedCase.account(), savedCase.id())
                .map(details -> new Listed(savedCase.id(), savedCase.capturedAt(), details, savedCase));
    }

    private SavedCase savedCase(CaseRow row, Map<UUID, Instant> activity) {
        var last = activity.getOrDefault(row.id(), row.capturedAt());
        return new SavedCase(
                row.id(),
                row.workspaceId(),
                row.accountId(),
                row.itemId(),
                row.itemVersion(),
                row.capturedAt(),
                retention.historyEnd(last.isAfter(row.capturedAt()) ? last : row.capturedAt()),
                json.readValue(row.dependencies(), Dependencies.class));
    }

    Optional<SavedCase> find(long workspace, long owner, UUID id) {
        return store.findCase(workspace, owner, id)
                .map(row -> readable(row, trials.lastActivity(workspace, owner, List.of(id))));
    }

    // The transaction of a trial's caller can belong to the workspace. The case belongs to a person.
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<SavedCase> findForTrial(long workspace, long owner, UUID id) {
        owners.ofJob(owner);
        return find(workspace, owner, id);
    }

    List<Listed> list(long workspace, long owner, @Nullable TimeUuidCursor cursor, int limit) {
        var page = store.findPage(
                workspace, owner, cursor == null ? null : cursor.at(), cursor == null ? null : cursor.id(), limit);
        var activity = trials.lastActivity(
                workspace,
                owner,
                page.stream().map(SavedCaseRepository.ListedRow::id).toList());
        return page.stream()
                .map(row -> new Listed(row.id(), row.capturedAt(), row.details(), readable(row.savedCase(), activity)))
                .toList();
    }

    private @Nullable SavedCase readable(CaseRow row, Map<UUID, Instant> activity) {
        try {
            return savedCase(row, activity);
        } catch (JacksonException invalid) {
            log.warn("case.read: cannot read saved case {}", row.id());
            return null;
        }
    }

    List<Owner> owners() {
        return store.findOwners();
    }

    /** SET NULL updates these same trials. As for source erasure, take their locks before the case. */
    boolean delete(long workspace, long owner, UUID savedCase) {
        trials.lockForDeletion(workspace, owner, savedCase);
        cleanup.ifPresent(c -> c.deleting(workspace, owner, savedCase));
        return store.deleteCase(workspace, owner, savedCase) == 1;
    }

    List<UUID> captureIds(long workspace, long owner) {
        return store.findCaptureIds(workspace, owner);
    }

    Optional<SavedCase> findCase(long workspace, long owner, UUID id) {
        return store.findCase(workspace, owner, id)
                .map(row -> savedCase(row, trials.lastActivity(workspace, owner, List.of(id))));
    }
}
