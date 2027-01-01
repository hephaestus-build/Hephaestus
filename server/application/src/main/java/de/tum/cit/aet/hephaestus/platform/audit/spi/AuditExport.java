package de.tum.cit.aet.hephaestus.platform.audit.spi;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

public interface AuditExport {
    List<Entry> portableEvents(long accountId, Instant since);

    /** Acting account IDs and event details stay out of the export because they can identify another person. */
    record Entry(
            @Nullable Instant occurredAt,
            @Nullable String eventType,
            @Nullable String result,
            @Nullable String ip,
            @Nullable String userAgent) {}
}
