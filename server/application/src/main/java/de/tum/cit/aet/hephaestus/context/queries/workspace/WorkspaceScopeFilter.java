package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Which repositories the instance syncs: the repository list of {@code hephaestus.sync.filters}, which is empty in
 * production, and the repositories that no workspace may hold.
 */
@Component
public class WorkspaceScopeFilter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceScopeFilter.class);

    private final Set<String> allowedRepositories;
    // Absent in a runtime role that holds no exclusion, and such a role adds no monitor.
    private final List<WorkspaceRepositoryExclusion> exclusions;

    public WorkspaceScopeFilter(SyncSchedulerProperties properties, List<WorkspaceRepositoryExclusion> exclusions) {
        this.exclusions = List.copyOf(exclusions);
        this.allowedRepositories = properties.filters().allowedRepositories().stream()
                .map(WorkspaceScopeFilter::normalize)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        log.info("Initialized repository filter: allowedRepositories={}", allowedRepositories);
    }

    /** GitHub installation discovery always reads github.com. */
    public boolean refusesNew(String nameWithOwner, @Nullable Long nativeId) {
        return refusesNew(installationExclusions(), nameWithOwner, nativeId);
    }

    /** Either the name or the ID can prevent discovery on the excluded server. */
    public boolean refusesNew(String nameWithOwner, @Nullable Long nativeId, ActiveConnection source) {
        return refusesNew(exclusionsFor(source.kind(), source.serverUrl()), nameWithOwner, nativeId);
    }

    private static boolean refusesNew(
            Stream<ExcludedRepository> exclusions, String nameWithOwner, @Nullable Long nativeId) {
        return exclusions.anyMatch(
                excluded -> excluded.hasName(nameWithOwner) || (nativeId != null && excluded.hasId(nativeId)));
    }

    /** A rename keeps the exclusion. A reused name cannot withdraw a different repository. */
    private static boolean isExcluded(
            Stream<ExcludedRepository> exclusions, String nameWithOwner, @Nullable Long nativeId) {
        return exclusions.anyMatch(excluded -> (nativeId == null || excluded.nativeId() == null)
                ? excluded.hasName(nameWithOwner)
                : excluded.hasId(nativeId));
    }

    public boolean excludesGitHubId(long nativeId) {
        return installationExclusions().anyMatch(excluded -> excluded.hasId(nativeId));
    }

    private Stream<ExcludedRepository> installationExclusions() {
        return excluded().filter(exclusion -> {
            var provider = exclusion.kind().providerType();
            return provider != null
                    && provider.installationOrigin()
                            .filter(origin -> ScmOrigin.same(origin, exclusion.serverUrl()))
                            .isPresent();
        });
    }

    private Stream<ExcludedRepository> exclusionsFor(IntegrationKind kind, String serverUrl) {
        return excluded()
                .filter(excluded -> excluded.kind().equals(kind) && ScmOrigin.same(serverUrl, excluded.serverUrl()));
    }

    /**
     * The exclusions that name this repository by its ID. Only these may take a repository away from a workspace. The
     * caller must know that the ID is from the tool and the server of the exclusion.
     */
    public List<ExcludedRepository> exclusionsOf(long nativeId) {
        return excluded().filter(excluded -> excluded.hasId(nativeId)).toList();
    }

    private Stream<ExcludedRepository> excluded() {
        return exclusions.stream().flatMap(exclusion -> exclusion.current().stream());
    }

    public boolean mayMonitor(ActiveConnection source, String nameWithOwner, long nativeId) {
        return isRepositoryAllowed(nameWithOwner)
                && !isExcluded(exclusionsFor(source.kind(), source.serverUrl()), nameWithOwner, nativeId);
    }

    /** The allow-lists, and then whether no workspace may hold this GitHub repository. */
    public boolean isGitHubRepositoryAllowed(@Nullable String nameWithOwner, @Nullable Long nativeId) {
        return nameWithOwner != null
                && isRepositoryAllowed(nameWithOwner)
                && !isExcluded(installationExclusions(), nameWithOwner, nativeId);
    }

    public boolean isRepositoryAllowed(@Nullable String nameWithOwner) {
        return nameWithOwner != null && isListed(nameWithOwner);
    }

    /** What reported a repository that the workspace does not monitor yet. */
    public enum Discovery {
        /** The setup of the workspace, which monitors the whole group. */
        SETUP,
        /** A later sync or event, which the filters limit. */
        LATER,
    }

    /**
     * Whether a workspace starts to monitor {@code nameWithOwner}, a repository its caller has already placed inside the
     * group. A workspace that selected its repositories monitors only those it already monitors.
     *
     * @param selected whether the workspace follows only the repositories it selected
     */
    public boolean startsMonitoring(boolean selected, String nameWithOwner, Discovery discovery) {
        return !selected && (discovery == Discovery.SETUP || isListed(nameWithOwner));
    }

    private boolean isListed(String nameWithOwner) {
        return allowedRepositories.isEmpty() || allowedRepositories.contains(normalize(nameWithOwner));
    }

    /** Whether the repository list is set. */
    public boolean isActive() {
        return !allowedRepositories.isEmpty();
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ENGLISH);
    }
}
