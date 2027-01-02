package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery.AccountSummary;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.SummaryRow;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The pause of a connection, as an admin sees it. */
public record ConnectionPauseDTO(
        @NonNull @Schema(description = "When an admin paused the connection")
        Instant since,

        @Nullable
        @Schema(
                description =
                        "The name of the admin who paused the connection; absent after the erasure of the account")
        String by) {
    static @Nullable ConnectionPauseDTO from(SummaryRow row, Map<Long, AccountSummary> admins) {
        if (row.pausedAt() == null) return null;
        var admin = row.pausedBy() == null ? null : admins.get(row.pausedBy());
        return new ConnectionPauseDTO(row.pausedAt(), admin == null ? null : admin.displayName());
    }
}
