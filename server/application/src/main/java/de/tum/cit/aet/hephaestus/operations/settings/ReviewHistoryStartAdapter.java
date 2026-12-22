package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.operations.settings.spi.ReviewHistoryStart;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Reads the time that the upgrade stored in the instance settings. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewHistoryStartAdapter implements ReviewHistoryStart {
    private final InstanceSettingsService settings;

    @Override
    public Instant reviewHistoryStart() {
        return Objects.requireNonNullElse(settings.get().getReviewHistorySince(), Instant.EPOCH);
    }
}
