package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.CaseHold;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCases;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class SavedCasesService implements SavedCases {
    private final OwnerScope owners;
    private final CaseHold hold;
    private final CaseRows rows;
    private final CaseAccess access;
    private final AvailableCases cases;
    private final CaseSaving saving;
    private final ReviewRequestTransactions transactions;
    private final OpenWork work;

    @Override
    public SavedCaseDTO save(PersonAct act, ReviewRequest request, @Nullable String note) {
        var saved = saving.save(act, request, note);
        return shown(act, request.workspaceId(), List.of(saved)).getFirst();
    }

    /** Asks the tools of the work, so it runs after the transaction that read the cases. */
    private List<SavedCaseDTO> shown(PersonAct act, long ws, List<SavedCaseDTO> found) {
        var opens = found.stream()
                .filter(saved -> saved.reference() instanceof ProviderReference.Visible)
                .map(SavedCaseDTO::itemId)
                .distinct()
                .filter(id -> work.opens(ws, act, Long.parseLong(id)))
                .collect(Collectors.toSet());
        return found.stream()
                .map(saved -> opens.contains(saved.itemId()) ? saved : saved.withoutWork())
                .toList();
    }

    @Override
    public CursorPageDTO<SavedCaseDTO> list(PersonAct act, long workspaceId, @Nullable String cursor, int size) {
        var page = transactions.read(() -> stored(act, workspaceId, cursor, size));
        return new CursorPageDTO<>(shown(act, workspaceId, page.content()), page.nextCursor());
    }

    private CursorPageDTO<SavedCaseDTO> stored(PersonAct act, long workspaceId, @Nullable String cursor, int size) {
        var page = rows.list(workspaceId, owners.fromPrincipal(act), TimeUuidCursor.newestFirst(cursor), size + 1);
        var admitted = page.stream()
                .limit(size)
                .filter(r -> {
                    var savedCase = r.data();
                    return savedCase != null && access.check(savedCase, false) == Access.AVAILABLE;
                })
                .toList();
        var visible = cases.shown(workspaceId, admitted);
        if (page.size() <= size) return new CursorPageDTO<>(visible, null);
        var last = page.get(size - 1);
        return new CursorPageDTO<>(visible, new TimeUuidCursor(last.capturedAt(), last.id()).encode());
    }

    @Override
    public SavedCaseDTO editNote(PersonAct act, long ws, UUID id, String note) {
        return edited(act, ws, () -> {
            var savedCase = editable(ws, hold.hold(act, ws), id);
            rows.editNote(savedCase, note);
            return savedCase;
        });
    }

    private SavedCaseDTO edited(PersonAct act, long ws, Supplier<CaseAccess.SavedCase> change) {
        var saved = transactions.write(() -> cases.saved(change.get()).orElseThrow(CaseHold::unknown));
        return shown(act, ws, List.of(saved)).getFirst();
    }

    private CaseAccess.SavedCase editable(long ws, long owner, UUID id) {
        var savedCase = rows.find(ws, owner, id).orElseThrow(CaseHold::unknown);
        if (access.check(savedCase, false) != Access.AVAILABLE) throw CaseHold.unknown();
        return savedCase;
    }

    @Override
    @Transactional
    public void delete(PersonAct act, long ws, UUID id) {
        if (!rows.delete(ws, hold.hold(act, ws), id)) throw CaseHold.unknown();
    }
}
