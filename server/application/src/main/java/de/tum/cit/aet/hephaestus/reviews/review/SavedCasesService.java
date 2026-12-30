package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import java.util.UUID;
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

    @Override
    public SavedCaseDTO save(PersonAct act, ReviewRequest request, @Nullable String note) {
        return saving.save(act, request, note);
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPageDTO<SavedCaseDTO> list(PersonAct act, long workspaceId, @Nullable String cursor, int size) {
        var page = rows.list(workspaceId, owners.fromPrincipal(act), TimeUuidCursor.decode(cursor), size + 1);
        var admitted = page.stream()
                .limit(size)
                .filter(r -> {
                    var capture = r.data();
                    return capture != null && access.check(capture, false) == Access.AVAILABLE;
                })
                .toList();
        var visible = cases.shown(workspaceId, admitted);
        if (page.size() <= size) return new CursorPageDTO<>(visible, null);
        var last = page.get(size - 1);
        return new CursorPageDTO<>(visible, new TimeUuidCursor(last.capturedAt(), last.id()).encode());
    }

    @Override
    @Transactional
    public SavedCaseDTO editNote(PersonAct act, long ws, UUID id, String note) {
        var capture = editable(ws, hold.hold(act, ws), id);
        rows.editNote(capture, note);
        return cases.saved(capture).orElseThrow(CaseHold::unknown);
    }

    @Override
    @Transactional
    public SavedCaseDTO editExpected(PersonAct act, long ws, UUID id, @Nullable ResultOutcome outcome) {
        var capture = editable(ws, hold.hold(act, ws), id);
        rows.editExpected(capture, outcome);
        return cases.saved(capture).orElseThrow(CaseHold::unknown);
    }

    private CaseAccess.Capture editable(long ws, long owner, UUID id) {
        var capture = rows.find(ws, owner, id).orElseThrow(CaseHold::unknown);
        if (access.check(capture, false) != Access.AVAILABLE) throw CaseHold.unknown();
        return capture;
    }

    @Override
    @Transactional
    public void delete(PersonAct act, long ws, UUID id) {
        if (!rows.delete(ws, hold.hold(act, ws), id)) throw CaseHold.unknown();
    }
}
