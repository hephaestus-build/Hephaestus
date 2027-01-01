package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess.Reviewed;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Decides who may open a run, and whether its kept work can still be read. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RunReaders {
    private final ReviewRunRepository runs;
    private final ReviewTargetRepository targets;
    private final ReviewRepository reviews;
    private final StandingWorkspaceAccess access;
    private final McpWorkspaceDirectory memberships;
    private final ReviewLiveQueryService live;
    private final SavedTrialInputs trials;
    private final WorkReadAccess work;
    private final PinnedEvidence evidence;
    private final ReviewRequestTransactions transactions;
    private final OpenWork open;

    /** The review of a run, without an access check. */
    Optional<Review> find(long workspace, UUID run) {
        return runs.review(workspace, run).flatMap(id -> reviews.findByIdAndWorkspaceId(id, workspace));
    }

    /**
     * Whether the person behind the request can open the work of the run now. {@link #require} knows only the stored
     * access. The tool of the work can be asked, so no transaction is open here.
     */
    boolean opens(RunHistory.Reader reader, UUID run) {
        long ws = reader.workspace();
        long item = transactions.writeOfWorkspace(ws, () -> require(reader, run).getItemId());
        var act = reader.act();
        return act != null && open.opens(ws, act, item);
    }

    void requireOpen(RunHistory.Reader reader, UUID run) {
        if (!opens(reader, run)) throw missing();
    }

    /** The review of a run that this reader may open. Each refusal reads like a run that does not exist. */
    Review require(RunHistory.Reader reader, UUID run) {
        try {
            return readable(reader, run);
        } catch (EntityNotFoundException _) {
            throw missing();
        }
    }

    private Review readable(RunHistory.Reader reader, UUID run) {
        long ws = reader.workspace();
        long account = reader.account();
        var review = find(ws, run).orElseThrow(RunReaders::missing);
        var id = review.getId();
        var own = reader.ownReview();
        if (own != null) {
            if (!id.equals(own) || review.getAudience() != ReviewAudience.PERSONAL || !access.isMember(ws, account))
                throw missing();
            var named = live.requireOwn(ws, review.getItemId(), id, account).practices();
            // The step can contain inputs of sibling targets. Every target must belong to this reader.
            if (!ownedRuns(targets.findByWorkspaceIdAndReviewIdOrderById(ws, id), account, named)
                    .contains(run)) throw missing();
        } else {
            if (review.getAudience() != ReviewAudience.OPERATIONAL || !memberships.hasAdminMembership(account, ws))
                throw missing();
            if (review.getKind() == ReviewKind.TRIAL
                    && (!reader.trialAccess().getAsBoolean()
                            || !Objects.equals(review.getRequestedById(), account)
                            || !trials.available(review))) throw missing();
        }
        work.requireReadable(ws, Set.of(Reviewed.of(review)), account);
        return review;
    }

    String availability(RunHistory.Reader reader, UUID run, Review review) {
        var pin = review.getRuntimePin();
        if (pin == null) {
            // Expiry clears the pin and keeps the manifest. Erasure clears both.
            if (review.getRuntimeManifestId() != null) return "expired";
            return runs.findByWorkspaceIdAndRunId(reader.workspace(), run)
                            .filter(row -> row.getLastPosition() > 0)
                            .isPresent()
                    ? "deleted"
                    : "unavailable";
        }
        return evidence.availability(
                RuntimeBinding.access(review, "run", run).forCase(review.getSavedCaseId()),
                review.getId(),
                run,
                pin,
                reader.account());
    }

    /** The runs whose every target belongs to this person and to a named practice. */
    static Set<UUID> ownedRuns(List<ReviewTarget> selected, long account, Set<Long> named) {
        var owned = new HashSet<UUID>();
        var shared = new HashSet<UUID>();
        for (var target : selected) {
            if (Objects.equals(target.getPerson(), account) && named.contains(target.getPracticeId()))
                owned.add(target.getRunId());
            else shared.add(target.getRunId());
        }
        owned.removeAll(shared);
        return owned;
    }

    /** Whether this run may still use the kept work of its own review. */
    boolean permits(Review review, UUID run) {
        var pin = review.getRuntimePin();
        return pin != null && evidence.permits(RuntimeBinding.access(review, "run", run), review.getId(), run, pin);
    }

    static EntityNotFoundException missing() {
        return new EntityNotFoundException("Run", "unavailable");
    }
}
