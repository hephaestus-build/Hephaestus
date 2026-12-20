package de.tum.cit.aet.hephaestus.accounts.auth.audit;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The portable part of one account's audit trail. Acting-account ids and details can identify someone else. */
@NamedInterface("account-audit-export")
public interface AccountAuditExport {
    List<Entry> portableEvents(long accountId, Instant since);

    @NamedInterface("account-audit-export")
    record Entry(
            @Nullable Instant occurredAt,
            @Nullable String eventType,
            @Nullable String result,
            @Nullable String ip,
            @Nullable String userAgent) {}
}
