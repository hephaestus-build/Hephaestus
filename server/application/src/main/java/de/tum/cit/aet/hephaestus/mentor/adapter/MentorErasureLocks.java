package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSource;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The locks of a person's erasure, one statement for each table, so that each lock waits for the one before it. */
@WorkspaceAgnostic("The mentor's rows are account-owned; row-level security scopes them to the bound account")
interface MentorErasureLocks extends Repository<MentorSource, UUID> {
    /** The order of every mentor eraser (transactions.mdx § 6). */
    default void lockAll(long account) {
        lockSources(account);
        lockRequests(account);
        lockEvents(account);
        lockEffects(account);
        lockMessages(account);
    }

    @Query(value = """
            SELECT id FROM mentor_source WHERE account_id = :account AND owner_kind = 'PERSONAL'
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<UUID> lockSources(@Param("account") long account);

    @Query(value = """
            SELECT id FROM mentor_request WHERE account_id = :account AND owner_kind = 'PERSONAL'
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<UUID> lockRequests(@Param("account") long account);

    @Query(value = """
            SELECT id FROM mentor_event WHERE account_id = :account AND owner_kind = 'PERSONAL'
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<UUID> lockEvents(@Param("account") long account);

    @Query(value = """
            SELECT id FROM mentor_effect WHERE account_id = :account AND owner_kind = 'PERSONAL'
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<UUID> lockEffects(@Param("account") long account);

    @Query(value = """
            SELECT id FROM mentor_message WHERE account_id = :account
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<UUID> lockMessages(@Param("account") long account);
}
