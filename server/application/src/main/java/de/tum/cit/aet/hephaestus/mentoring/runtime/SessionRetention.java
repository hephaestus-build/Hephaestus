package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CopyingSourceRetention;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What a session erases by age. The due set grows once a week, so a long conversation is built again about once a
 * week and not each day. A message becomes due with seven to fourteen days left before its limit, so a session that
 * cannot run for some days still keeps the limit.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionRetention {
    private static final Duration EARLY = Duration.ofDays(14);
    private static final Duration MIN_AGE = Duration.ofDays(1);
    private static final LocalTime START = LocalTime.of(3, 45);

    private final FeedbackRetentionProperties properties;
    private final List<CopyingSourceRetention> copyingSources;
    private final Clock clock;

    /**
     * The transcripts hold what a tool read. They go at the shortest retention of a source that a tool result can have
     * copied, and never later than a copy of the work.
     */
    JsonNode answer(long workspace) {
        var limit = properties.feedbackRetention();
        var sources = copyingSources.stream()
                .map(source -> source.retentionByWorkspace().get(workspace))
                .filter(Objects::nonNull);
        var copies = Collections.min(
                Stream.concat(Stream.of(limit, PinnedEvidence.LONGEST), sources).toList());
        var week = week(clock.instant());
        return JsonNodeFactory.instance
                .objectNode()
                .put("messages", week.minus(dueAge(limit)).toString())
                .put("copies", week.minus(dueAge(copies)).toString())
                .put("next", week.plus(Duration.ofDays(7)).toString());
    }

    /** The start of the retention week that holds this time: Sunday at 03:45 UTC. */
    static Instant week(Instant now) {
        var at = now.atZone(ZoneOffset.UTC);
        var start = at.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)).with(START);
        return (start.isAfter(at) ? start.minusWeeks(1) : start).toInstant();
    }

    static Duration dueAge(Duration limit) {
        var age = limit.minus(EARLY);
        return age.compareTo(MIN_AGE) < 0 ? MIN_AGE : age;
    }
}
