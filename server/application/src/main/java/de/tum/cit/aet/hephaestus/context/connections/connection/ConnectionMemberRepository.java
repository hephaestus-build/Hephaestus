package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.QueryHint;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The version of a connection stays when a choice about its people changes, because no writer of the connection decides
 * from it. These updates do not flush: the caller can be about to change more of the connection, and that is one write.
 */
@Transactional(readOnly = true, propagation = Propagation.MANDATORY)
interface ConnectionMemberRepository extends Repository<ConnectionMember, ConnectionMember.Id> {
    record Choice(long workspaceId, long connectionId, boolean peopleCanJoin, boolean setsRoles) {}

    @Transactional(readOnly = true)
    @NativeQuery("""
        SELECT workspace_id, id AS connection_id, people_can_join, sets_roles FROM connection
        WHERE workspace_id IN (:workspaceIds) AND (people_can_join OR sets_roles)
        """)
    List<Choice> findChoices(Collection<Long> workspaceIds);

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("An event names only its connection, which belongs to one workspace")
    @NativeQuery("SELECT workspace_id FROM connection WHERE id = :connectionId AND people_can_join")
    Optional<Long> findWorkspaceToJoin(long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @NativeQuery(
            "UPDATE connection SET people_can_join = :join WHERE id = :connectionId AND workspace_id = :workspaceId")
    int letJoin(long workspaceId, long connectionId, boolean join);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @NativeQuery("UPDATE connection SET sets_roles = true WHERE id = :connectionId AND workspace_id = :workspaceId")
    int setRoles(long workspaceId, long connectionId);

    @Transactional(readOnly = true)
    @NativeQuery("SELECT id FROM connection WHERE workspace_id = :workspaceId AND link_required ORDER BY id")
    List<Long> findRequiredLinks(long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        UPDATE connection SET link_required = NOT link_required
        WHERE workspace_id = :workspaceId AND link_required <> (id = ANY(CAST(:connectionIds AS bigint[])))
        """)
    int requireLinks(long workspaceId, Long[] connectionIds);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        UPDATE connection SET people_can_join = false, sets_roles = false, link_required = false
        WHERE workspace_id = :workspaceId AND (people_can_join OR sets_roles OR link_required)
        """)
    void forget(long workspaceId);

    record Listing(long accountId, boolean here, boolean elsewhere) {}

    @Transactional(readOnly = true)
    @NativeQuery("""
        SELECT account_id, bool_or(connection_id = :connectionId) AS here, bool_or(connection_id <> :connectionId) AS elsewhere
        FROM connection_member WHERE workspace_id = :workspaceId GROUP BY account_id
        """)
    List<Listing> findListings(long workspaceId, long connectionId);

    /** Writes the memberships that the caller added before the rows that name them. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @NativeQuery("""
        INSERT INTO connection_member (workspace_id, account_id, connection_id)
        SELECT :workspaceId, account_id, :connectionId FROM unnest(CAST(:accountIds AS bigint[])) AS listed(account_id)
        ORDER BY account_id
        ON CONFLICT DO NOTHING
        """)
    void list(long workspaceId, long connectionId, Long[] accountIds);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        DELETE FROM connection_member
        WHERE workspace_id = :workspaceId AND connection_id = :connectionId
          AND account_id = ANY(CAST(:accountIds AS bigint[]))
        """)
    void unlist(long workspaceId, long connectionId, Long[] accountIds);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        INSERT INTO connection_member (workspace_id, account_id, connection_id)
        SELECT workspace_id, account_id, :now FROM connection_member
        WHERE workspace_id = :workspaceId AND connection_id = :earlier
        ON CONFLICT DO NOTHING
        """)
    void copyList(long workspaceId, long earlier, long now);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("DELETE FROM connection_member WHERE workspace_id = :workspaceId AND connection_id = :connectionId")
    void deleteList(long workspaceId, long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        INSERT INTO connection_member (workspace_id, account_id, connection_id)
        SELECT workspace_id, :target, connection_id FROM connection_member
        WHERE workspace_id = :workspaceId AND account_id = :source
        ON CONFLICT DO NOTHING
        """)
    void absorb(long workspaceId, long target, long source);
}
