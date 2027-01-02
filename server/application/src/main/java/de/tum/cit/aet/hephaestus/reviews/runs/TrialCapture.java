package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceCopies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Checks the same selection before a trial copies work and again while it holds the workspace lock. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class TrialCapture {
    private final StandingWorkspaceAccess admins;
    private final EvidenceCopies copies;
    private final PersonDataCopyRecorder recorder;
    private final ProductItemQuery items;
    private final TrialPlanner planner;
    private final WorkspaceQueries workspaces;
    private final ReviewRequestTransactions transactions;
    private final Optional<RuntimeClient> runtime;

    /** Only Reviews creates a selection. The caller can keep the snapshot, but cannot change the approved versions. */
    @NamedInterface(name = "review", propagate = false)
    public static final class Selection {
        private final ReviewRequest request;
        private final ItemRef item;
        private final ItemSnapshot snapshot;
        private final TrialPlanner.Plan plan;

        private Selection(ReviewRequest request, ItemRef item, ItemSnapshot snapshot, TrialPlanner.Plan plan) {
            this.request = request;
            this.item = item;
            this.snapshot = snapshot;
            this.plan = plan;
        }

        public ItemRef item() {
            return item;
        }

        public ItemSnapshot snapshot() {
            return snapshot;
        }
    }

    /** Capturing the item and saving its evidence share one copy fence and one record of the people in the copy. */
    public <T> T capture(
            PersonAct act, ReviewRequest request, BiFunction<Selection, PersonDataCopyRecorder.Capture, T> save) {
        long ws = request.workspaceId();
        long owner = act.requireSelf();
        if (request.kind() != ReviewKind.TRIAL
                || !Objects.equals(request.requestedById(), owner)
                || !admins.mayAdminister(ws, owner))
            throw new EntityNotFoundException("We could not find that saved case.");
        if (runtime.isEmpty())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.CASE_WORK_UNREADABLE);
        try (var _ = copies.capture(ws);
                var copied = recorder.begin()) {
            var item = items.require(ws, request.itemId());
            var pinned = items.pin(item, request.version());
            var plan = transactions.read(
                    () -> planner.plan(request, workspaces.findById(ws).orElseThrow(), item, pinned));
            items.hold(pinned, null).ifPresent(reason -> {
                throw ReviewRequestRejected.held(reason);
            });
            return save.apply(new Selection(request, item, pinned, plan), copied);
        }
    }

    /** The caller holds the workspace and account locks from case admission until the case is stored. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean unchanged(Selection selection) {
        var request = selection.request;
        var workspace = workspaces.findById(request.workspaceId()).orElseThrow();
        var current = planner.plan(request, workspace, selection.item, selection.snapshot);
        return current.version().id() == selection.plan.version().id()
                && current.questions().equals(selection.plan.questions());
    }
}
