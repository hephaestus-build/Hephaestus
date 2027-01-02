package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.evidence.ArtifactsRetiring;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.runs.RuntimeControls;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RuntimeWithdrawal {
    private final ReviewRepository reviews;
    private final ReviewTermination termination;
    private final ConversationContextLocks context;
    private final PracticesPrivacyRepository rows;
    private final DerivedCheckEraser checks;
    private final Optional<RuntimeControls> controls;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void retire(ArtifactsRetiring retiring) {
        long ws = retiring.workspaceId();
        var links = new HashSet<>(retiring.links());
        if (links.isEmpty()) return;
        boolean withdrawn = retiring.reason() == ArtifactsRetiring.Reason.WITHDRAWN;
        boolean expired = retiring.reason() == ArtifactsRetiring.Reason.EXPIRED;
        if (withdrawn) context.exclude(List.of(ws));
        // PostgreSQL compares UUIDs as unsigned bytes. Even an unattached capture can race its first start.
        var locked = new ArrayList<Review>();
        links.stream()
                .map(ArtifactsRetiring.Link::reviewId)
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .forEach(id -> reviews.lockByIdAndWorkspaceId(id, ws).ifPresent(locked::add));
        var matched = new ArrayList<UUID>();
        var derived = new ArrayList<UUID>();
        for (var review : locked) {
            var manifest = review.getRuntimeManifestId();
            if (manifest == null) {
                if (withdrawn
                        && review.getRuntimePin() == null
                        && review.getStatus().isTerminal()) {
                    for (var link : links) {
                        if (link.historical() && link.reviewId().equals(review.getId())) {
                            derived.addAll(rows.historicalChecks(ws, review.getId(), link.manifestId()));
                            if (review.getKind() == ReviewKind.TRIAL) review.setReport(null);
                        }
                    }
                }
                continue;
            }
            if (!links.contains(new ArtifactsRetiring.Link(review.getId(), manifest))) continue;
            if (expired && review.getRuntimePin() == null) continue;
            matched.add(review.getId());
            if (!review.getStatus().isTerminal()) termination.cancel(ws, review.getId());
            review.setRuntimePin(null);
            controls.ifPresent(c -> c.request(review, true));
            if (!expired) review.setRuntimeManifestId(null);
            if (review.getKind() == ReviewKind.TRIAL) review.setReport(null);
        }
        if (withdrawn && !matched.isEmpty()) derived.addAll(rows.runtimeChecks(ws, matched));
        if (!derived.isEmpty()) checks.erase(ws, derived, CheckErasureCause.WITHDRAWAL);
        if (matched.isEmpty()) return;
        rows.clearRuntimeClosures(ws, matched);
        rows.deleteRuntimeEvents(ws, matched);
    }
}
