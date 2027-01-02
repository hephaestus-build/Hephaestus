package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Finds the scopes whose credential reads a repository on its own provider. Each tool has one bean. */
public interface RepositoryScopeProvider {
    record Scope(long workspaceId, long connectionId) {}

    /**
     * The active scopes that monitor each of these repositories of one provider and hold a usable credential, by the native
     * id of the repository. A repository without such a scope is left out.
     */
    Map<Long, List<Scope>> getActiveScopesForRepositories(long serverId, Collection<Long> repositoryNativeIds);
}
