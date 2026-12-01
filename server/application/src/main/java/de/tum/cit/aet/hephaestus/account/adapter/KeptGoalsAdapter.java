package de.tum.cit.aet.hephaestus.account.adapter;

import de.tum.cit.aet.hephaestus.account.PersonalGoals;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.KeptGoals;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Tells the mentor which goals that an answer read the account still keeps. An account has at most one goal. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class KeptGoalsAdapter implements KeptGoals {
    private final PersonalGoals goals;

    @Override
    public Set<String> kept(long accountId, Collection<String> goalIds) {
        var kept = goals.keptGoalId(accountId);
        if (kept == null) return Set.of();
        return goalIds.stream().filter(kept.toString()::equals).collect(Collectors.toSet());
    }
}
