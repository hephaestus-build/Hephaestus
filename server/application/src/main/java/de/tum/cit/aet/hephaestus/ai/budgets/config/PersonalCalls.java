package de.tum.cit.aet.hephaestus.ai.budgets.config;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService.MonthWindow;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads the ledger rows of personal calls. They have no workspace, and the ledger opens them only to a step that says so. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
@OwnerScope.StoredOwnerOperation
class PersonalCalls {
    private final LlmUsageEventRepository usage;
    private final ActorPlaces places;

    public LlmUsageEventRepository.PersonalSpend spend(long accountId, MonthWindow month) {
        return Objects.requireNonNull(read(() -> usage.personalSpend(accountId, month.from(), month.to())));
    }

    public Optional<LlmUsageEvent> lock(UUID callId) {
        return Objects.requireNonNull(read(() -> usage.lockCall(callId, null)));
    }

    private <T> @Nullable T read(Supplier<T> query) {
        var found = new AtomicReference<@Nullable T>();
        // A pending change needs the binding of its own owner.
        usage.flush();
        places.inNoWorkspace(() -> found.set(query.get()));
        return found.get();
    }
}
