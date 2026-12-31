package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
final class RestoredOwnerContent {
    private static final int PAGE_SIZE = 256;

    private final JdbcTemplate jdbc;
    private final List<RestoredRecordDeletions> records;

    RestoredOwnerContent(JdbcTemplate jdbc, List<RestoredRecordDeletions> records) {
        this.jdbc = jdbc;
        this.records = records;
    }

    void deleteAgain(Set<UUID> recordIds) {
        if (recordIds.isEmpty()) return;

        // The manifest has record IDs only. Each owning adapter checks them under each account's row policy.
        long afterId = 0L;
        while (true) {
            var page = jdbc.query(
                    "SELECT id FROM account WHERE id > ? ORDER BY id LIMIT ?",
                    (rs, row) -> rs.getLong(1),
                    afterId,
                    PAGE_SIZE);
            if (page.isEmpty()) return;
            for (long accountId : page) for (var owner : records) owner.deleteAgain(accountId, recordIds);
            afterId = page.getLast();
        }
    }
}
