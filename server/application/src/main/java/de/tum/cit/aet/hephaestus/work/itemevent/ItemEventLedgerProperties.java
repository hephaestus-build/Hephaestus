package de.tum.cit.aet.hephaestus.work.itemevent;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

// Pending events depend on operator changes, so fast retries only repeat the refusal.
// Retirement bounds the queue lifetime; batch size bounds each sweep's queued work.
/**
 * Bounds of the item event ledger.
 *
 * @param pendingRetryAfter How long the ledger waits before it offers a recorded or waiting item event for review
 *     again.
 * @param pendingLapseAfter Age at which an item event that is still recorded or waiting expires. It keeps its
 *     reason if that is CONSENT_WITHHELD, COMMIT_AUTHOR_UNKNOWN or COMMITS_UNREADABLE, otherwise the reason is
 *     PENDING_DEADLINE_EXCEEDED. The age counts from when the event occurred.
 * @param sweepBatchSize Most item events that each step of the ledger sweep handles. The sweep runs every 15 minutes.
 * @param quietWindow How long the window stays open after the newest occasion of other item kinds. The default is
 *     2 minutes. Zero lets each occasion reach its readiness edge at once.
 * @param quietWindowCap Longest the window stays open for other item kinds, counted from the first occasion. The
 *     default is 10 minutes.
 * @param pullRequestQuietWindow How long a pull request or merge request waits after its newest occasion. The default
 *     is 30 minutes. Zero lets each occasion reach its readiness edge at once.
 * @param pullRequestQuietWindowCap Longest a pull request or merge request waits, counted from the first occasion.
 *     The default is 60 minutes.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.item-event-ledger")
public record ItemEventLedgerProperties(
        @DurationMin(nanos = 1) @DefaultValue("PT1H") Duration pendingRetryAfter,
        @DurationMin(nanos = 1) @DefaultValue("P7D") Duration pendingLapseAfter,
        @Min(1) @DefaultValue("200") int sweepBatchSize,
        @DurationMin(nanos = 1) @DefaultValue("P30D") Duration retainFor,
        @DurationMin(nanos = 0) @DefaultValue("PT2M") Duration quietWindow,
        @DurationMin(nanos = 1) @DefaultValue("PT10M") Duration quietWindowCap,
        @DurationMin(nanos = 0) @DefaultValue("PT30M") Duration pullRequestQuietWindow,
        @DurationMin(nanos = 1) @DefaultValue("PT60M") Duration pullRequestQuietWindowCap) {
    private static final ItemKind PULL_REQUEST = new ItemKind("scm.pull_request");

    public Duration quietWindowFor(ItemKind kind) {
        return PULL_REQUEST.equals(kind) ? pullRequestQuietWindow : quietWindow;
    }

    public Duration quietWindowCapFor(ItemKind kind) {
        return PULL_REQUEST.equals(kind) ? pullRequestQuietWindowCap : quietWindowCap;
    }
}
