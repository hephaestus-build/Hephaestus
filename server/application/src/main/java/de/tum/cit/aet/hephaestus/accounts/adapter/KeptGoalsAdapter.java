package de.tum.cit.aet.hephaestus.accounts.adapter;

import de.tum.cit.aet.hephaestus.accounts.PersonalGoals;
import de.tum.cit.aet.hephaestus.accounts.spi.KeptGoals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Tells the mentor which goals the account still keeps, and which goal a new check-in follows up. An account has at most one goal. */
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

    @Override
    public @Nullable UUID lockCurrentGoal(long accountId) {
        return goals.lockKeptGoalId(accountId);
    }

    @Override
    public Optional<Goal> current(long accountId) {
        return goals.keptGoal(accountId);
    }
}
