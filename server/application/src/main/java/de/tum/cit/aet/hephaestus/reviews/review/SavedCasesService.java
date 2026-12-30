package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.reviews.context.CaseFiles;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceCopies;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.Objects;
import java.util.Optional;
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
    private final StandingWorkspaceAccess admins;
    private final EvidenceCopies copies;
    private final PersonDataCopyRecorder recorder;
    private final CaseCaptures captures;
    private final CaseHold hold;
    private final ReviewRequestTransactions transactions;
    private final CaseFiles files;
    private final CaseRows rows;
    private final CaseAccess access;
    private final Optional<RuntimeClient> runtime;
    private final PinnedEvidence evidence;
    private final AvailableCases cases;

    /** Pin and capture outside the write transaction, as for a review. */
    @Override
    public SavedCaseDTO save(PersonAct act, ReviewRequest request, @Nullable String note) {
        long ws = request.workspaceId();
        long owner = act.requireSelf();
        if (request.kind() != ReviewKind.TRIAL
                || !Objects.equals(request.requestedById(), owner)
                || !admins.mayAdminister(ws, owner)) throw CaseHold.unknown();
        try (var admission = copies.capture(ws);
                var copied = recorder.begin()) {
            var taken = captures.take(request, owner, admission, copied);
            var capture = taken.capture();
            var material = runtime.map(ignored -> new CaseRows.Material(
                    taken.pinned(),
                    taken.sources(),
                    evidence.saveCase(
                            new PinnedSources.Access(
                                    ws, owner, "calibration", capture.id().toString(), 1, "OPERATIONAL"),
                            capture.id(),
                            capture.item(),
                            capture.version())));
            return transactions.write(() -> {
                hold.hold(act, ws);
                if (access.check(capture, true) != Access.AVAILABLE
                        || !captures.sources(request, taken.pinned()).equals(taken.sources()))
                    throw new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.VERSION_CHANGED,
                            "The work or the practice changed. Save the case again.");
                rows.insert(capture, note);
                if (material.isPresent()) rows.attach(capture, material.orElseThrow());
                else files.store(ws, owner, capture.id(), taken.frozen());
                return cases.saved(capture).orElseThrow(CaseHold::unknown);
            });
        }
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
