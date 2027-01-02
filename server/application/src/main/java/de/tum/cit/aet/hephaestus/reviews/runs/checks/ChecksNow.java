package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckValidity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What holds now, and why a check no longer does. Each call reads the checks, their marks and the work, so a
 * correction, an erasure or a change of the work shows at once.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "check", propagate = false)
public class ChecksNow {
    private final CheckRepository checks;
    private final CheckFreshness freshness;

    /**
     * What holds now for one item, practice and subject: the newest check of each workflow that checks the practice,
     * newest first. It does not ask whether the work changed since: {@link #lapsed} does.
     */
    @Transactional(readOnly = true)
    public List<ReviewCheck> holdsNow(long workspaceId, long itemId, long practiceId, About about) {
        return checks.findHolding(workspaceId, itemId, practiceId, about.accountId(), about.role());
    }

    /**
     * One outcome for the checks that hold now, when several workflows check the practice. One Not met decides. Then
     * Could not determine, because one workflow could not judge. Then Met, and Does not apply only when each says so.
     */
    public static Optional<CheckOutcome> outcome(Collection<ReviewCheck> holding) {
        var outcomes = holding.stream().map(ReviewCheck::getOutcome).toList();
        for (var decisive : List.of(CheckOutcome.NOT_MET, CheckOutcome.COULD_NOT_DETERMINE, CheckOutcome.MET))
            if (outcomes.contains(decisive)) return Optional.of(decisive);
        return outcomes.stream().findFirst();
    }

    /**
     * Why each of the checks no longer says what holds. A check that holds, and one whose work cannot be read now,
     * has no entry. It may read the work in its tool.
     */
    public Map<UUID, NoLongerHolds> lapsed(long workspaceId, Collection<ReviewCheck> rows) {
        if (rows.isEmpty()) return Map.of();
        var marked = Set.copyOf(checks.findMarkedIncorrectIds(
                workspaceId, rows.stream().map(ReviewCheck::getId).distinct().toArray(UUID[]::new)));
        var lapsed = new HashMap<UUID, NoLongerHolds>();
        freshness.sourceValidity(workspaceId, rows).forEach((id, validity) -> {
            if (marked.contains(id)) lapsed.put(id, NoLongerHolds.MARKED_INCORRECT);
            else if (validity instanceof CheckValidity.Old old && old.reason() != null) lapsed.put(id, old.reason());
        });
        return Map.copyOf(lapsed);
    }

    /**
     * The ones among the checks whose work changed or is gone since their review read it. The caller holds the lock
     * that it needs: one call answers for all checks of a text.
     */
    public Set<UUID> outOfDate(long workspaceId, Collection<ReviewCheck> rows) {
        var out = new HashSet<UUID>();
        freshness.sourceValidity(workspaceId, rows).forEach((id, validity) -> {
            if (validity instanceof CheckValidity.Old old
                    && (old.reason() == NoLongerHolds.WORK_CHANGED || old.reason() == NoLongerHolds.WORK_GONE))
                out.add(id);
        });
        return Set.copyOf(out);
    }
}
