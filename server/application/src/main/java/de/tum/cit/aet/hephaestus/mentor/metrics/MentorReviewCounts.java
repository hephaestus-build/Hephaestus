package de.tum.cit.aet.hephaestus.mentor.metrics;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Disposition;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Counts the events that the board review intake opened or recorded. */
@Component
@ConditionalOnServerRole
public final class MentorReviewCounts {
    private final Counter opened;
    private final Map<Reason, Counter> recorded = new EnumMap<>(Reason.class);

    public MentorReviewCounts(MeterRegistry registry) {
        opened = registry.counter(
                MentorMetrics.REVIEW_EVENT, "disposition", label(Disposition.OPENED), "reason", label(null));
        for (Reason reason : Reason.values()) {
            recorded.put(
                    reason,
                    registry.counter(
                            MentorMetrics.REVIEW_EVENT,
                            "disposition",
                            label(Disposition.RECORDED),
                            "reason",
                            label(reason)));
        }
    }

    public void eventTaken(@Nullable Reason refusal) {
        (refusal == null ? opened : Objects.requireNonNull(recorded.get(refusal))).increment();
    }

    private static String label(@Nullable Enum<?> code) {
        return code == null ? "none" : code.name().toLowerCase(Locale.ROOT);
    }
}
