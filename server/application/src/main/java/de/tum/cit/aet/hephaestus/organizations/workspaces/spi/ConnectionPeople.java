package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What each connection says about the people of its workspace. Connections stores it with the connection, and Workspaces
 * decides from it who is a member.
 *
 * <p>A caller that changes something holds the workspace row for update, so that no other change runs at the same time.
 */
public interface ConnectionPeople {
    Choice choice(long workspaceId);

    /**
     * @param joining the connections whose people can join. One that ended stays, so a reconnect lets the same people
     *     join again
     * @param roles the connection whose provider roles also give ADMIN here
     */
    record Choice(Set<Long> joining, @Nullable Long roles) {
        public boolean letsJoin(long connectionId) {
            return joining.contains(connectionId);
        }

        /** Every other connection makes only a MEMBER. */
        public boolean setsRoles(long connectionId) {
            return roles != null && roles == connectionId && letsJoin(connectionId);
        }

        /**
         * Whether a complete reading of the connection that sets roles ends every membership that it does not list and
         * that nothing else holds. A person whom an admin brings back then stays only while the provider lists them.
         */
        public boolean followsRoles() {
            return roles != null && letsJoin(roles);
        }
    }

    /** The connection that sets roles, by workspace. A workspace without one is absent. */
    Map<Long, Long> roleConnections(Collection<Long> workspaceIds);

    /** The workspace that people from this connection can join. */
    Optional<Long> workspaceToJoin(long connectionId);

    void letJoin(long workspaceId, long connectionId, boolean join);

    /** Lets the people of this connection join, and makes it the one that sets roles. */
    void setRoles(long workspaceId, long connectionId);

    /** The connections whose account a new member has to link, in the order of their IDs. */
    List<Long> requiredLinks(long workspaceId);

    /** @return whether that changed anything */
    boolean requireLinks(long workspaceId, Collection<Long> connectionIds);

    /** No connection of the workspace lets people join, sets roles or has to be linked any more. */
    void forget(long workspaceId);

    Listed listed(long workspaceId, long connectionId);

    /**
     * @param here the accounts that this connection listed when it was last read
     * @param elsewhere the accounts that another connection of the workspace listed
     */
    record Listed(Set<Long> here, Set<Long> elsewhere) {}

    /** The connection lists these accounts. Each one has a membership row. */
    void list(long workspaceId, long connectionId, Collection<Long> accountIds);

    void unlist(long workspaceId, long connectionId, Collection<Long> accountIds);

    /** Another connection takes over the choice and the list of an earlier one. */
    void replace(long workspaceId, long earlier, long now);

    /** The target keeps its memberships and gets those of the source, so each connection that listed either lists it. */
    void absorb(long workspaceId, long targetAccountId, long sourceAccountId);
}
