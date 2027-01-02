package de.tum.cit.aet.hephaestus.platform.privacy;

import io.micrometer.core.instrument.Counter;
import java.time.Duration;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The wait of {@link PersonDataOpenWrites} with a limit that a test chooses. A test cannot move the start of the wait
 * back for a transaction that only reads: the start also decides which of these transactions hold the erasure.
 */
public final class OpenWritesWait {
    private OpenWritesWait() {}

    public static boolean holdUp(
            UUID request,
            PersonDataRequestRepository requests,
            TransactionTemplate transactions,
            JdbcTemplate jdbc,
            Duration limit,
            Counter failures) {
        return PersonDataOpenWrites.holdUp(request, requests, transactions, jdbc, limit, failures);
    }
}
