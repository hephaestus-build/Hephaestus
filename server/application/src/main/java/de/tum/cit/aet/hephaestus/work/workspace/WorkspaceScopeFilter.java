package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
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
 * Which repositories the instance syncs: the allow-lists of {@code hephaestus.sync.filters}, which are empty in
 * production, and the repositories that no workspace may hold. {@link OrganizationFilter} answers for the organization.
 */
@Component
public class WorkspaceScopeFilter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceScopeFilter.class);

    private final OrganizationFilter organizations;
    private final Set<String> allowedRepositories;
    // Absent in a runtime role that holds no exclusion, and such a role adds no monitor.
    private final List<WorkspaceRepositoryExclusion> exclusions;

    public WorkspaceScopeFilter(
            SyncSchedulerProperties properties,
            OrganizationFilter organizations,
            List<WorkspaceRepositoryExclusion> exclusions) {
        this.organizations = organizations;
        this.exclusions = List.copyOf(exclusions);
        this.allowedRepositories = properties.filters().allowedRepositories().stream()
                .map(WorkspaceScopeFilter::normalize)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        log.info("Initialized repository filter: allowedRepositories={}", allowedRepositories);
    }

    /** Whether the recurring sync runs in a workspace whose source account is {@code account}. */
    public boolean isWorkspaceAllowed(@Nullable String account) {
        return organizations.allows(account);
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

    /**
     * Whether a workspace of {@code account} may monitor this repository. The organization filter applies to that
     * account for a repository inside it, which may be a nested group, and to the repository's first segment otherwise.
     */
    public boolean mayMonitor(@Nullable String account, ActiveConnection source, RepositoryToMonitor monitor) {
        String nameWithOwner = monitor.getNameWithOwner();
        return listsAllow(account, nameWithOwner)
                && !isExcluded(exclusionsFor(source.kind(), source.serverUrl()), nameWithOwner, monitor.getNativeId());
    }

    /**
     * Whether the allow-lists let the recurring sync reach a repository that a workspace of {@code account} monitors.
     * It runs only in a workspace whose own account the lists allow, wherever the repository lies.
     */
    public boolean isSynchronized(String account, String nameWithOwner) {
        return organizations.allows(account) && listsAllow(account, nameWithOwner);
    }

    private boolean listsAllow(@Nullable String account, String nameWithOwner) {
        return isInside(account, nameWithOwner)
                ? isGroupRepositoryAllowed(account, nameWithOwner)
                : isRepositoryAllowed(nameWithOwner);
    }

    private boolean isInside(@Nullable String account, String nameWithOwner) {
        return account != null && nameWithOwner.toLowerCase(Locale.ENGLISH).startsWith(normalize(account) + "/");
    }

    /** The allow-lists, and then whether no workspace may hold this GitHub repository. */
    public boolean isGitHubRepositoryAllowed(@Nullable String nameWithOwner, @Nullable Long nativeId) {
        return nameWithOwner != null
                && isRepositoryAllowed(nameWithOwner)
                && !isExcluded(installationExclusions(), nameWithOwner, nativeId);
    }

    public boolean isRepositoryAllowed(@Nullable String nameWithOwner) {
        if (nameWithOwner == null) {
            return false;
        }

        // The first segment is the organization, also of a repository in a nested group.
        return organizations.allows(nameWithOwner.split("/", -1)[0]) && isListed(nameWithOwner);
    }

    /**
     * Whether a workspace of {@code group} may handle {@code nameWithOwner}, a repository its caller has already placed
     * inside that group. The organization filter applies to that group, so an allowed nested group is not judged by
     * its root segment; the repository filter still has to name the repository exactly.
     */
    public boolean isGroupRepositoryAllowed(@Nullable String group, String nameWithOwner) {
        return organizations.allows(group) && isListed(nameWithOwner);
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
     * group of {@code account}. A workspace that selected its repositories monitors only those it already monitors.
     *
     * @param selected whether the workspace follows only the repositories it selected
     */
    public boolean startsMonitoring(String account, boolean selected, String nameWithOwner, Discovery discovery) {
        return !selected && (discovery == Discovery.SETUP || isGroupRepositoryAllowed(account, nameWithOwner));
    }

    private boolean isListed(String nameWithOwner) {
        return allowedRepositories.isEmpty() || allowedRepositories.contains(normalize(nameWithOwner));
    }

    /** Whether one of the two lists is set. */
    public boolean isActive() {
        return organizations.isSet() || !allowedRepositories.isEmpty();
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ENGLISH);
    }
}
