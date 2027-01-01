package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess.Reviewed;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A run's admitted results share the original capture. Recheck the original grant and any separate reader. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RunCheckCustody {
    private final ReviewRequestTransactions transactions;
    private final ReviewTargetRepository targets;
    private final PinnedEvidence evidence;
    private final WorkReadAccess work;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<UUID, List<Long>> accounts(long workspaceId, List<UUID> ids) {
        return transactions.writeOfWorkspace(workspaceId, () -> {
            var grants = new HashMap<UUID, Optional<List<Long>>>();
            var permitted = new HashMap<UUID, List<Long>>();
            var rows = targets.receipts(workspaceId, ids);
            var reader = SecurityUtils.getCurrentAccountId();
            var items = rows.stream()
                    .map(ReviewTargetRepository.Receipt::getReview)
                    .filter(r -> r.getAudience() == ReviewAudience.OPERATIONAL)
                    .map(Reviewed::of)
                    .collect(Collectors.toSet());
            var readable = reader.map(account -> work.readable(workspaceId, items, account))
                    .orElse(Set.of());
            for (var row : rows) {
                var review = row.getReview();
                if (reader.isPresent()
                        && review.getAudience() == ReviewAudience.OPERATIONAL
                        && !readable.contains(Reviewed.of(review))) continue;
                grants.computeIfAbsent(row.getRun(), run -> accounts(review, run, reader))
                        .ifPresent(copy -> permitted.put(row.getCheck(), copy));
            }
            return permitted;
        });
    }

    private Optional<List<Long>> accounts(Review review, UUID run, Optional<Long> reader) {
        var pin = review.getRuntimePin();
        var manifest = review.getRuntimeManifestId();
        if (pin == null
                || manifest == null
                || review.getKind() == ReviewKind.TRIAL
                || !manifest.toString().equals(pin.at("/manifest/id").asString(""))
                || !Long.toString(review.getItemId()).equals(pin.path("work").asString(""))
                || !pin.path("revision").asString("").equals(review.getItemVersion())) return Optional.empty();
        var access = RuntimeBinding.access(review, "run", run);
        if (reader.isPresent()
                && reader.orElseThrow() != access.accountId()
                && !evidence.availability(access, review.getId(), run, pin, reader.orElseThrow())
                        .equals("available")) return Optional.empty();
        return evidence.resultAccounts(access, review.getId(), run, pin);
    }
}
