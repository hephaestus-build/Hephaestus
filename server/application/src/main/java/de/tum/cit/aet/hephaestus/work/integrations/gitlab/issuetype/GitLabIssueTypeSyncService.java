package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuetype;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueTypeRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * Synchronizes GitLab work item types as IssueType entities.
 * <p>
 * GitLab groups have work item types (Issue, Task, Epic, Incident, etc.)
 * available via the {@code group.workItemTypes} GraphQL field.
 * These are mapped to {@link IssueType} entities at the organization level.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabIssueTypeSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabIssueTypeSyncService.class);
    private static final String GET_WORK_ITEM_TYPES_DOCUMENT = "GetGroupWorkItemTypes";

    private final IssueTypeRepository issueTypeRepository;
    private final OrganizationRepository organizationRepository;
    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabSyncProperties gitLabProperties;
    private final SourceWrites sourceWrites;
    private final RepositorySources repositorySources;

    public GitLabIssueTypeSyncService(
            IssueTypeRepository issueTypeRepository,
            OrganizationRepository organizationRepository,
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabSyncProperties gitLabProperties,
            SourceWrites sourceWrites,
            RepositorySources repositorySources) {
        this.issueTypeRepository = issueTypeRepository;
        this.organizationRepository = organizationRepository;
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.gitLabProperties = gitLabProperties;
        this.sourceWrites = sourceWrites;
        this.repositorySources = repositorySources;
    }

    /**
     * Syncs work item types for a group as IssueType entities.
     *
     * @param scopeId    the workspace scope ID
     * @param groupPath  the full path of the GitLab group
     * @return number of issue types synced
     */
    public int syncIssueTypesForGroup(Long scopeId, String groupPath) {
        String safeGroupPath = sanitizeForLog(groupPath);

        // ADR 0012: a group path is unique only on its own GitLab instance.
        Organization organization = ScmReadTarget.providerId(repositorySources, scopeId, IntegrationKind.GITLAB)
                .flatMap(providerId -> organizationRepository.findByLoginIgnoreCaseAndProviderId(groupPath, providerId))
                .orElse(null);
        if (organization == null) {
            log.debug("Organization not found, skipping issue type sync: groupPath={}", safeGroupPath);
            return 0;
        }
        long organizationId = organization.getId();

        try {
            SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITLAB);
            graphQlClientProvider.waitIfRateLimitLow(scopeId);

            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            ClientGraphQlResponse response = ScmGraphQlRead.execute(
                    client.documentName(GET_WORK_ITEM_TYPES_DOCUMENT).variable("fullPath", groupPath));

            var handleResult = responseHandler.handle(response, "issue types for " + safeGroupPath, log);
            if (handleResult.action() != GitLabGraphQlResponseHandler.HandleResult.Action.CONTINUE) {
                return 0;
            }
            if (!GitLabGraphQlResponseHandler.isGroup(Objects.requireNonNull(response), organization.getNativeId())) {
                log.warn("Skipped issue type sync: reason=notTheStoredGroup, groupPath={}", safeGroupPath);
                return 0;
            }

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> nodes = (List<Map<String, Object>>) (List<?>) Objects.requireNonNull(response)
                    .field("group.workItemTypes.nodes")
                    .toEntityList(Map.class);

            if (nodes == null || nodes.isEmpty()) {
                log.debug("No work item types found: groupPath={}", safeGroupPath);
                return 0;
            }

            // GitLab has answered: the write is its own short transaction, so no connection waits on GitLab.
            int synced = sourceWrites.write(grant, () -> store(organizationId, nodes));

            log.info("Synced GitLab issue types: groupPath={}, count={}", safeGroupPath, synced);
            return synced;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.info("Issue type sync interrupted: groupPath={}", safeGroupPath);
            return 0;
        } catch (ConnectionEndedException e) {
            log.info("Stopped issue type sync: reason=connectionEnded, scopeId={}", scopeId);
            return 0;
        } catch (SyncRunLostException | DataAccessException | TransactionException e) {
            // A failed write is not a GitLab error: the caller sees it, as it did when the sync ran in one transaction.
            throw e;
        } catch (Exception e) {
            log.warn("Issue type sync failed: groupPath={}", safeGroupPath, e);
            return 0;
        }
    }

    /** Stores the work item types that GitLab listed and disables the ones it no longer lists. */
    private int store(Long organizationId, List<Map<String, Object>> nodes) {
        Organization org = organizationRepository.findById(organizationId).orElse(null);
        if (org == null) {
            return 0;
        }
        Set<String> syncedIds = new HashSet<>();
        int synced = 0;
        for (Map<String, Object> node : nodes) {
            IssueType issueType = processWorkItemType(node, org);
            if (issueType != null) {
                syncedIds.add(issueType.getNativeId());
                synced++;
            }
        }
        disableStaleIssueTypes(organizationId, syncedIds);
        return synced;
    }

    @Nullable
    private IssueType processWorkItemType(Map<String, Object> node, Organization org) {
        String globalId = (String) node.get("id");
        String name = (String) node.get("name");
        String iconName = (String) node.get("iconName");

        if (globalId == null || name == null) return null;

        IssueType issueType = issueTypeRepository
                .findByOrganizationIdAndNativeId(org.getId(), globalId)
                .orElse(null);

        if (issueType == null) {
            issueType = new IssueType();
            issueType.setNativeId(globalId);
            issueType.setOrganization(org);
        }

        issueType.setName(name);
        issueType.setColor(mapIconToColor(name, iconName));
        issueType.setEnabled(true);
        issueType.setLastSyncAt(Instant.now());

        return issueTypeRepository.save(issueType);
    }

    private void disableStaleIssueTypes(Long organizationId, Set<String> syncedIds) {
        List<IssueType> existing = issueTypeRepository.findAllByOrganizationId(organizationId);
        int disabled = 0;
        for (IssueType it : existing) {
            if (!syncedIds.contains(it.getNativeId()) && it.isEnabled()) {
                it.setEnabled(false);
                issueTypeRepository.save(it);
                disabled++;
            }
        }
        if (disabled > 0) {
            log.info("Disabled stale issue types: orgId={}, count={}", organizationId, disabled);
        }
    }

    /**
     * Maps GitLab work item type name/icon to a color.
     * Follows the convention used by GitHub issue type sync.
     */
    static IssueType.Color mapIconToColor(@Nullable String name, @Nullable String iconName) {
        if (name == null) return IssueType.Color.GRAY;
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "issue" -> IssueType.Color.BLUE;
            case "task" -> IssueType.Color.GREEN;
            case "incident" -> IssueType.Color.RED;
            case "epic" -> IssueType.Color.PURPLE;
            case "objective" -> IssueType.Color.ORANGE;
            case "key result", "key_result" -> IssueType.Color.YELLOW;
            case "test case", "test_case" -> IssueType.Color.PINK;
            default -> IssueType.Color.GRAY;
        };
    }
}
