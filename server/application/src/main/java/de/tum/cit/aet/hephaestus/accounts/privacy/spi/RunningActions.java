package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Duration;
import java.util.Collection;

/** An erasure can wait for an action while its row exists and has no end time. */
public interface RunningActions {
    boolean anyRunningByKey(Collection<String> idempotencyKeys);

    boolean sendingSlackMessage(long accountId, Duration limit);
}
