package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.ProviderAccount;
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

    /** Whether the recurring sync runs in this workspace. */
    public boolean isWorkspaceAllowed(Workspace workspace) {
        return organizations.allows(workspace.getAccountLogin());
    }

    /**
     * Whether a repository that no workspace monitors yet must stay out. Its name or its ID is enough: a refusal takes
     * nothing away, and the name also protects while the ID of the excluded repository is not known.
     *
     * @param nativeId the provider's own ID, or null for a caller that has only the name
     */
    public boolean refusesNew(String nameWithOwner, @Nullable Long nativeId) {
        return excluded()
                .anyMatch(
                        excluded -> excluded.hasName(nameWithOwner) || (nativeId != null && excluded.hasId(nativeId)));
    }

    /**
     * Whether nothing of this repository may be read, which the allow-lists cannot override. The ID decides, so another
     * repository that took the old name stays. The name decides only while one of the two IDs is not known.
     */
    private boolean isExcluded(String nameWithOwner, @Nullable Long nativeId) {
        return isExcluded(nameWithOwner, nativeId, null);
    }

    /** The same question for a workspace whose source is {@code source}. Without a source, every exclusion counts. */
    private boolean isExcluded(String nameWithOwner, @Nullable Long nativeId, @Nullable IntegrationKind source) {
        return excluded()
                .filter(excluded -> source == null || excluded.kind() == source)
                .anyMatch(excluded -> (nativeId == null || excluded.nativeId() == null)
                        ? excluded.hasName(nameWithOwner)
                        : excluded.hasId(nativeId));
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
     * Whether {@code workspace} may monitor this repository. The organization filter applies to the workspace's own
     * account for a repository inside it, which may be a nested group, and to the repository's first segment otherwise.
     */
    public boolean mayMonitor(Workspace workspace, @Nullable IntegrationKind source, RepositoryToMonitor monitor) {
        String nameWithOwner = monitor.getNameWithOwner();
        return listsAllow(workspace.getAccountLogin(), nameWithOwner)
                && !isExcluded(nameWithOwner, monitor.getNativeId(), source);
    }

    /**
     * Whether the allow-lists let the recurring sync reach a repository that a workspace of {@code account} monitors.
     * It runs only in a workspace whose own account the lists allow, wherever the repository lies.
     */
    public boolean isSynchronized(String account, String nameWithOwner) {
        return organizations.allows(account) && listsAllow(account, nameWithOwner);
    }

    private boolean listsAllow(String account, String nameWithOwner) {
        return isInside(account, nameWithOwner)
                ? isGroupRepositoryAllowed(account, nameWithOwner)
                : isRepositoryAllowed(nameWithOwner);
    }

    private boolean isInside(@Nullable String account, String nameWithOwner) {
        return account != null && nameWithOwner.toLowerCase(Locale.ENGLISH).startsWith(normalize(account) + "/");
    }

    /** The allow-lists, and then whether no workspace may hold this GitHub repository. */
    public boolean isGitHubRepositoryAllowed(@Nullable String nameWithOwner, @Nullable Long nativeId) {
        return nameWithOwner != null && isRepositoryAllowed(nameWithOwner) && !isExcluded(nameWithOwner, nativeId);
    }

    public boolean isRepositoryAllowed(@Nullable String nameWithOwner) {
        if (nameWithOwner == null) {
            return false;
        }

        // The first segment is the organization, also of a repository in a nested group.
        return organizations.allows(nameWithOwner.split("/", -1)[0]) && isListed(nameWithOwner);
    }

    /**
     * Whether {@code workspace} may handle {@code nameWithOwner}, a repository its caller has already placed inside the
     * workspace's own group. The organization filter applies to that group, so an allowed nested group is not judged by
     * its root segment; the repository filter still has to name the repository exactly.
     */
    public boolean isRepositoryAllowed(Workspace workspace, String nameWithOwner) {
        return isGroupRepositoryAllowed(workspace.getAccountLogin(), nameWithOwner);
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
     */
    public boolean startsMonitoring(ProviderAccount account, String nameWithOwner, Discovery discovery) {
        return account.repositorySelection() != RepositorySelection.SELECTED
                && (discovery == Discovery.SETUP || isGroupRepositoryAllowed(account.accountLogin(), nameWithOwner));
    }

    private boolean isGroupRepositoryAllowed(String group, String nameWithOwner) {
        return organizations.allows(group) && isListed(nameWithOwner);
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
