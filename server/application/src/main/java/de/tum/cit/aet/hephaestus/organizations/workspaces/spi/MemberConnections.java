package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.util.Collection;
import java.util.Set;

/**
 * The connections whose people can join a workspace, and what each one holds. A membership stands while one of these
 * connections lists the person, or while an invitation or an owner role holds it.
 *
 * <p>Each command locks the workspace row for update, so a sync of any connection and a change here take turns. The
 * caller holds no connection row before it, except the end of a connection, which locks the workspace row first.
 */
public interface MemberConnections {
    /** The connections that let people join, also those that ended and would again after a reconnect. */
    Set<Long> of(long workspaceId);

    Setting read(long workspaceId, long connectionId);

    /**
     * @param enabled whether people from the connection can join
     * @param setsRoles whether the connection also decides who is an admin
     * @param onlyThroughThis how many current members nothing else holds
     */
    record Setting(boolean enabled, boolean setsRoles, long onlyThroughThis) {}

    /** What letting these people join would do. It creates no account and changes nothing. */
    Preview preview(long workspaceId, Collection<PersonIdentity> listed);

    /**
     * @param listed the people, each counted once whatever number of identities they have
     * @param joining those who are not a member now and did not leave by themselves
     */
    record Preview(long listed, long joining) {}

    /**
     * Stores the choice of an admin, with an audit entry. Turning it on admits nobody: the next sync does. Turning it
     * off ends the memberships that only this connection holds.
     *
     * @return whether it changed the choice
     * @throws org.springframework.dao.ConcurrencyFailureException if another request holds an account that would lose
     *     its membership. Nothing changes then
     */
    boolean change(long workspaceId, long connectionId, boolean enabled, long adminAccountId);

    /** The connection ended. The choice stays, so a reconnect lets the same people join again. */
    void release(long workspaceId, long connectionId);

    /** Another connection to the same account takes the place of one that ended. Nobody leaves. */
    void replace(long workspaceId, long connectionId, long by);
}
