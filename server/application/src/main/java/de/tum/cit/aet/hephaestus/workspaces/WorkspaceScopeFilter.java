package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.ProviderAccount;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import jakarta.annotation.PostConstruct;
import java.util.Collections;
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
 * Filters which workspaces and repositories are actively monitored/synced.
 * <p>
 * <strong>Purpose:</strong> In development, you don't want to sync hundreds of repositories
 * from every GitHub App installation. This filter lets you focus on specific orgs/repos
 * while keeping all workspace metadata intact.
 * <p>
 * <strong>How it works:</strong>
 * <ul>
 *   <li>If both filter lists are empty → everything is allowed (production behavior)</li>
 *   <li>If org filter is set → only workspaces with matching accountLogin are monitored</li>
 *   <li>If repo filter is set → only matching repositories are synced</li>
 * </ul>
 *
 * @see SyncSchedulerProperties.FilterProperties
 */
@Component
public class WorkspaceScopeFilter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceScopeFilter.class);

    private final Set<String> allowedOrganizations;
    private final Set<String> allowedRepositories;
    // Absent in a runtime role that holds no exclusion, and such a role adds no monitor.
    private final List<WorkspaceRepositoryExclusion> exclusions;

    public WorkspaceScopeFilter(SyncSchedulerProperties properties, List<WorkspaceRepositoryExclusion> exclusions) {
        this.exclusions = List.copyOf(exclusions);
        SyncSchedulerProperties.FilterProperties filters = properties.filters();
        log.debug(
                "Received SyncSchedulerProperties.filters: allowedOrganizations={}, allowedRepositories={}",
                filters.allowedOrganizations(),
                filters.allowedRepositories());
        this.allowedOrganizations = normalizeSet(filters.allowedOrganizations());
        this.allowedRepositories = normalizeSet(filters.allowedRepositories());
    }

    @PostConstruct
    void logConfiguration() {
        if (isActive()) {
            log.info(
                    "Initialized workspace scope filter: status=ACTIVE, allowedOrganizations={}, allowedRepositories={}",
                    allowedOrganizations,
                    allowedRepositories);
        } else {
            log.info("Initialized workspace scope filter: status=INACTIVE");
        }
    }

    public boolean isWorkspaceAllowed(Workspace workspace) {
        if (!isActive()) {
            return true;
        }
        if (workspace == null) {
            return false;
        }
        return allowedOrganizations.isEmpty() || allowedOrganizations.contains(normalize(workspace.getAccountLogin()));
    }

    /**
     * Check if a workspace is allowed by its ID.
     * When only workspace ID is available and no org filter is active, returns true.
     * This is used by work.scm services that do not have direct access to Workspace entities.
     *
     * @param workspaceId the workspace ID
     * @return true if allowed (or if org filter is not active)
     */
    public boolean isWorkspaceAllowed(Long workspaceId) {
        // If no org filter is configured, all workspaces are allowed
        if (allowedOrganizations.isEmpty()) {
            return true;
        }
        // With only workspaceId, we can't check org - caller must ensure appropriate filtering
        // This is a fallback for when workspace entity is not available
        // In practice, the scheduler (which has workspace access) does org-level filtering
        return workspaceId != null;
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
        return isOrganizationAllowed(account) && listsAllow(account, nameWithOwner);
    }

    private boolean listsAllow(String account, String nameWithOwner) {
        return isInside(account, nameWithOwner)
                ? isGroupRepositoryAllowed(account, nameWithOwner)
                : isRepositoryAllowed(nameWithOwner);
    }

    private boolean isInside(@Nullable String account, String nameWithOwner) {
        String group = normalize(account);
        return group != null && nameWithOwner.toLowerCase(Locale.ENGLISH).startsWith(group + "/");
    }

    /** The allow-lists, and then whether no workspace may hold this GitHub repository. */
    public boolean isGitHubRepositoryAllowed(@Nullable String nameWithOwner, @Nullable Long nativeId) {
        return nameWithOwner != null && isRepositoryAllowed(nameWithOwner) && !isExcluded(nameWithOwner, nativeId);
    }

    public boolean isRepositoryAllowed(@Nullable String nameWithOwner) {
        if (nameWithOwner == null) {
            return false;
        }

        // Extract org from "org/repo" format and check against org filter
        if (!allowedOrganizations.isEmpty()) {
            String org = nameWithOwner.split("/", -1)[0];
            if (!allowedOrganizations.contains(normalize(org))) {
                return false;
            }
        }

        // Check specific repository filter (if configured)
        if (!allowedRepositories.isEmpty() && !allowedRepositories.contains(normalize(nameWithOwner))) {
            return false;
        }

        return true;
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
        return isOrganizationAllowed(group)
                && (allowedRepositories.isEmpty() || allowedRepositories.contains(normalize(nameWithOwner)));
    }

    public boolean isOrganizationAllowed(String login) {
        if (allowedOrganizations.isEmpty()) {
            return true;
        }
        return allowedOrganizations.contains(normalize(login));
    }

    public boolean isActive() {
        return !(allowedOrganizations.isEmpty() && allowedRepositories.isEmpty());
    }

    private Set<String> normalizeSet(Set<String> values) {
        if (values == null || values.isEmpty()) {
            return Collections.emptySet();
        }
        return values.stream()
                .map(this::normalize)
                .filter(s -> s != null && !s.isEmpty())
                .collect(Collectors.toSet());
    }

    private @Nullable String normalize(@Nullable String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ENGLISH);
    }
}
