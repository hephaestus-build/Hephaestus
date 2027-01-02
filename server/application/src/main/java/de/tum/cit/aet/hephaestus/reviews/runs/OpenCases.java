package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/** Which saved cases have work that a person can open now. The access to the saved copy is a separate check. */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "review", propagate = false)
@RequiredArgsConstructor
public class OpenCases {
    private final TrialCases cases;
    private final ReviewRequestTransactions transactions;
    private final OpenWork work;

    /** Asks the tools of the work, so never call it inside a transaction. */
    public Set<UUID> among(PersonAct act, long ws, Collection<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        var items = transactions.read(() -> items(ws, act.requireSelf(), ids));
        var open = items.values().stream()
                .distinct()
                .filter(item -> work.opens(ws, act, item))
                .collect(Collectors.toSet());
        return items.entrySet().stream()
                .filter(entry -> open.contains(entry.getValue()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private Map<UUID, Long> items(long ws, long account, Collection<UUID> ids) {
        var items = new HashMap<UUID, Long>();
        for (var id : ids) {
            try {
                items.put(id, cases.forTrial(ws, account, id).item());
            } catch (EntityNotFoundException ended) {
                // Nobody opens the work through a case that ended.
            }
        }
        return items;
    }
}
