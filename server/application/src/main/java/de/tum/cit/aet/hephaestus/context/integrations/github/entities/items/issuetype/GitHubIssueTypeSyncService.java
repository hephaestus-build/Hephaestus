package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.LARGE_PAGE_SIZE;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Whole;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueType;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueTypeColor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for syncing GitHub Issue Types from the organization level via GraphQL.
 */
@Service
public class GitHubIssueTypeSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueTypeSyncService.class);
    private static final String GET_ISSUE_TYPES_DOCUMENT = "GetOrganizationIssueTypes";

    private final IssueTypeRepository issueTypeRepository;
    private final OrganizationRepository organizationRepository;
    private final WorkspaceRoots.Organizations links;
    private final SyncTargetProvider syncTargetProvider;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;

    public GitHubIssueTypeSyncService(
            IssueTypeRepository issueTypeRepository,
            OrganizationRepository organizationRepository,
            WorkspaceRoots.Organizations links,
            SyncTargetProvider syncTargetProvider,
            SyncSchedulerProperties syncSchedulerProperties,
            SourceWrites sourceWrites,
            GitHubReads reads) {
        this.issueTypeRepository = issueTypeRepository;
        this.organizationRepository = organizationRepository;
        this.links = links;
        this.syncTargetProvider = syncTargetProvider;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.sourceWrites = sourceWrites;
        this.reads = reads;
    }

    /**
     * Sync all issue types for a scope from its GitHub organization.
     *
     * @param scopeId The scope to sync issue types for
     * @return Number of issue types synced, or -1 if skipped due to cooldown
     */
    public int syncIssueTypesForScope(Long scopeId) {
        var source = reads.begin(scopeId);
        SourceGrant grant = GitHubReads.writeGrant(source);
        Optional<SyncMetadata> metadataOpt = syncTargetProvider.getSyncMetadata(scopeId, grant.connection());
        if (metadataOpt.isEmpty()) {
            log.warn("Scope not found, cannot sync issue types: scopeId={}", scopeId);
            return 0;
        }

        SyncMetadata metadata = metadataOpt.get();
        String orgLogin = metadata.organizationLogin();
        if (orgLogin == null) {
            log.debug("Skipped issue type sync: reason=noOrganization, scopeId={}", scopeId);
            return 0;
        }
        String logScopeId = scopeId.toString();

        if (!metadata.needsIssueTypesSync(syncSchedulerProperties.cooldownMinutes())) {
            log.debug("Skipped issue type sync: reason=cooldownActive, scopeId={}", scopeId);
            return -1;
        }

        Long organizationId =
                links.organizationOf(scopeId, grant.connection().connectionId()).orElse(null);
        if (organizationId == null) {
            log.warn("The connection has no linked organization: scopeId={}", logScopeId);
            return 0;
        }
        Organization organization =
                organizationRepository.findById(organizationId).orElse(null);
        if (organization == null) {
            log.warn("Organization not found in database: scopeId={}", logScopeId);
            return 0;
        }

        log.info("Starting issue type sync: scopeId={}", logScopeId);

        var listed = reads.list(
                source,
                ListQuery.nodes(GET_ISSUE_TYPES_DOCUMENT, "organization.issueTypes", GHIssueType.class)
                        .of("organization.databaseId", organization.getNativeId())
                        .allCounted(),
                new Arguments(Map.of("login", orgLogin), Map.of(), new Page(LARGE_PAGE_SIZE, true)));
        if (!(listed instanceof Whole<GHIssueType> types)) {
            log.warn("Kept stored issue types: reason=incompleteList, scopeId={}", logScopeId);
            return 0;
        }
        Integer written = sourceWrites.writeWithRetry(grant, () -> writeIssueTypes(organizationId, types));
        if (written == null) {
            log.warn("Organization not found in database: scopeId={}", logScopeId);
            return 0;
        }

        syncTargetProvider.updateScopeSyncTimestamp(
                scopeId, grant.connection(), WorkspaceSyncStates.Part.ISSUE_TYPES, Instant.now());
        log.info("Completed issue type sync: scopeId={}, issueTypeCount={}", logScopeId, written);
        return written;
    }

    /**
     * Replaces the stored issue types with the whole list.
     *
     * @return the number stored, or {@code null} if the organization no longer exists
     */
    private @Nullable Integer writeIssueTypes(Long organizationId, Whole<GHIssueType> types) {
        Organization organization =
                organizationRepository.findById(organizationId).orElse(null);
        if (organization == null) {
            return null;
        }
        Set<String> syncedIds = new HashSet<>();
        for (GHIssueType graphQlType : types.items()) {
            syncIssueType(graphQlType, organization);
            syncedIds.add(graphQlType.getId());
        }
        removeDeletedIssueTypes(organizationId, syncedIds);
        return types.items().size();
    }

    private void removeDeletedIssueTypes(Long organizationId, Set<String> syncedIds) {
        if (syncedIds.isEmpty()) {
            return;
        }
        List<IssueType> existingTypes = issueTypeRepository.findAllByOrganizationId(organizationId);
        for (IssueType existingType : existingTypes) {
            if (!syncedIds.contains(existingType.getNativeId())) {
                issueTypeRepository.delete(existingType);
                log.debug("Removed deleted issue type: issueTypeName={}", existingType.getName());
            }
        }
    }

    private void syncIssueType(GHIssueType graphQlType, Organization organization) {
        String id = graphQlType.getId();

        IssueType issueType = issueTypeRepository
                .findByOrganizationIdAndNativeId(organization.getId(), id)
                .orElseGet(() -> {
                    IssueType newType = new IssueType();
                    newType.setNativeId(id);
                    return newType;
                });

        issueType.setName(graphQlType.getName());
        issueType.setDescription(graphQlType.getDescription());
        issueType.setColor(convertColor(graphQlType.getColor()));
        issueType.setEnabled(Boolean.TRUE.equals(graphQlType.getIsEnabled()));
        issueType.setOrganization(organization);

        // Mark sync timestamp
        issueType.setLastSyncAt(Instant.now());

        issueTypeRepository.save(issueType);
    }

    /**
     * Find or create an issue type from webhook payload data.
     */
    @Transactional
    public IssueType findOrCreateFromWebhook(
            String nodeId,
            String name,
            @Nullable String description,
            @Nullable String color,
            boolean isEnabled,
            Organization organization) {
        return issueTypeRepository
                .findByOrganizationIdAndNativeId(organization.getId(), nodeId)
                .orElseGet(() -> {
                    IssueType newType = new IssueType();
                    newType.setNativeId(nodeId);
                    newType.setName(name);
                    newType.setDescription(description);
                    newType.setColor(parseColor(color));
                    newType.setEnabled(isEnabled);
                    newType.setOrganization(organization);
                    return issueTypeRepository.save(newType);
                });
    }

    private IssueType.Color convertColor(GHIssueTypeColor graphQlColor) {
        if (graphQlColor == null) {
            return IssueType.Color.GRAY;
        }
        try {
            return IssueType.Color.valueOf(graphQlColor.name());
        } catch (IllegalArgumentException e) {
            log.warn("Unknown issue type color, using GRAY as fallback: color={}", graphQlColor);
            return IssueType.Color.GRAY;
        }
    }

    private IssueType.Color parseColor(@Nullable String colorString) {
        if (colorString == null || colorString.isBlank()) {
            return IssueType.Color.GRAY;
        }
        try {
            return IssueType.Color.valueOf(colorString.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warn("Unknown issue type color, using GRAY as fallback: color={}", colorString);
            return IssueType.Color.GRAY;
        }
    }
}
