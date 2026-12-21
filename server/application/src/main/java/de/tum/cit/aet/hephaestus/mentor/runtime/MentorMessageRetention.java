package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJobRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes the mentor's messages at the age that feedback has too ({@link FeedbackRetentionProperties}). The conversation
 * retention job runs it every 15 minutes ({@code ConversationRetentionSweeper#sweep}), under that job's lock. After a
 * restore, the next run deletes them again, so the journal names none of them.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("A message belongs to its account; the owner function deletes the old ones of every account")
public class MentorMessageRetention {
    /** A message goes up to this much before its limit, so a run that fails or spends its budget leaves time. */
    static final Duration EARLY = Duration.ofDays(1);

    /** The messages that one statement deletes at most, so no statement holds its locks for long. */
    static final int BATCH = 500;

    /** A run starts no batch after this, so a backlog drains over several runs. */
    static final Duration BUDGET = Duration.ofMinutes(5);

    private final MentorPlaceRepository places;
    private final FeedbackRetentionProperties properties;
    private final TransactionTemplate transaction;
    private final PrivacyJobRuns runs;
    private final Clock clock;

    MentorMessageRetention(
            MentorPlaceRepository places,
            FeedbackRetentionProperties properties,
            TransactionTemplate transaction,
            PrivacyJobRuns runs,
            Clock clock) {
        this.places = places;
        this.properties = properties;
        this.transaction = transaction;
        this.runs = runs;
        this.clock = clock;
    }

    /**
     * One bounded run: batches until one comes back short. A run that spends its budget leaves old messages in place,
     * so it is not a success.
     */
    public void sweepNow() {
        Instant before = clock.instant().minus(properties.feedbackRetention()).plus(EARLY);
        Instant deadline = clock.instant().plus(BUDGET);
        try {
            long affected = 0;
            int batch;
            do {
                batch = Objects.requireNonNull(transaction.execute(status -> places.expireMessages(before, BATCH)));
                affected += batch;
            } while (batch == BATCH && !clock.instant().isAfter(deadline));
            runs.mentorMessagesExpired(batch < BATCH, affected);
        } catch (RuntimeException failed) {
            runs.mentorMessageExpiryFailed();
            throw failed;
        }
    }
}
