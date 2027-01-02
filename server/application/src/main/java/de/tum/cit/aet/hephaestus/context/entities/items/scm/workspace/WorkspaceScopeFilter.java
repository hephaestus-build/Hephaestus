package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Which repositories the instance syncs: the repository list of {@code hephaestus.sync.filters}.
 */
@Component
public class WorkspaceScopeFilter implements RepositoryScopeFilter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceScopeFilter.class);

    private final Set<String> allowedRepositories;

    public WorkspaceScopeFilter(SyncSchedulerProperties properties) {
        this.allowedRepositories = properties.filters().allowedRepositories().stream()
                .map(WorkspaceScopeFilter::normalize)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        log.info("Initialized repository filter: allowedRepositories={}", allowedRepositories);
    }

    @Override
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

    @Override
    public boolean isActive() {
        return !allowedRepositories.isEmpty();
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ENGLISH);
    }
}
