package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Duration;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** An erasure can wait for an action while its row exists and has no end time. */
public interface RunningActions {
    Set<UUID> running(Collection<UUID> actionIds);

    boolean anyRunningByKey(Collection<String> idempotencyKeys);

    boolean sendingSlackMessage(long accountId, Duration limit);
}
