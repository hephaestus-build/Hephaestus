package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredMentorDeletions;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest.DeliveryFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Erasure recovery deletes again what a person's own conversation delete removed from the mentor's store. The fact names
 * no person, so each account deletes, under its own row policy, only the listed rows that it owns. The tombstone and
 * the stop go through the same statements as the delete itself, so a replay has the delete's effect.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
public class MentorConversationRecoveryAdapter implements RestoredMentorDeletions {
    private final NamedParameterJdbcTemplate jdbc;
    private final OwnerScope owners;
    private final MentorSourceRepository rows;
    private final TransactionTemplate transactions;

    public MentorConversationRecoveryAdapter(
            NamedParameterJdbcTemplate jdbc,
            OwnerScope owners,
            MentorSourceRepository rows,
            PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.owners = owners;
        this.rows = rows;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public void deleteAgain(long accountId, ConversationEntriesDeleted deletion) {
        transactions.executeWithoutResult(status -> {
            owners.ofJob(accountId);
            for (UUID source : owned("mentor_source", accountId, deletion.mentorSourceIds())) {
                var _ = rows.markDeleted(source, accountId);
            }
            for (UUID request : owned("mentor_request", accountId, deletion.mentorRequestIds())) {
                var _ = rows.stop(request, accountId, DeliveryFence.SOURCE_DELETED.name());
            }
            delete("mentor_message", accountId, deletion.mentorMessageIds());
            delete("mentor_place", accountId, deletion.mentorPlaceIds());
        });
    }

    /** The listed ids of the table that this account owns and the restore brought back. */
    private List<UUID> owned(String table, long accountId, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query(
                "SELECT id FROM " + table + " WHERE account_id = :account AND id IN (:ids) ORDER BY id",
                Map.of("account", accountId, "ids", ids),
                (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class)));
    }

    private void delete(String table, long accountId, List<UUID> ids) {
        if (ids.isEmpty()) return;
        var _ = jdbc.update(
                "DELETE FROM " + table + " WHERE account_id = :account AND id IN (:ids)",
                Map.of("account", accountId, "ids", ids));
    }
}
