package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Duration;
import java.util.Collection;
import java.util.List;

/** An erasure can wait for an action while its row exists and has no end time. */
public interface RunningActions {
    boolean anyRunningByKey(Collection<String> idempotencyKeys);

    Duration SLACK_SEND_LIMIT = Duration.ofHours(24);

    boolean sendingSlackMessage(long accountId, Duration limit);

    /** A write that outlived the wait can still have left a reply in Slack. */
    List<ExternalDelivery> overdueSlackReplies(long accountId, Duration limit);
}
