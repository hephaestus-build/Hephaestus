package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
final class RestoredOwnerContent {
    private static final int PAGE_SIZE = 256;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final List<RestoredRecordDeletions> records;

    RestoredOwnerContent(JdbcTemplate jdbc, TransactionTemplate transactions, List<RestoredRecordDeletions> records) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.records = records;
    }

    void deleteAgain(Set<UUID> recordIds) {
        if (recordIds.isEmpty()) return;

        // The manifest has record IDs only. Each owning adapter checks them under each account's row policy.
        long afterId = 0L;
        while (true) {
            long after = afterId;
            // Only a transaction binds the organization, and the row policy refuses an unbound read.
            var page = Objects.requireNonNull(transactions.execute(status -> jdbc.query(
                    "SELECT id FROM account WHERE id > ? ORDER BY id LIMIT ?",
                    (rs, row) -> rs.getLong(1),
                    after,
                    PAGE_SIZE)));
            if (page.isEmpty()) return;
            for (long accountId : page) for (var owner : records) owner.deleteAgain(accountId, recordIds);
            afterId = page.getLast();
        }
    }
}
