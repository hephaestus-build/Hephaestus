package de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants.extractEntityId;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabReadTarget;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabGroupProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission.ProjectRead;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Result;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * Reads and syncs a single GitLab project.
 * <p>
 * Fetches project metadata using the {@code GetProject} query, which also
 * includes the parent group. Both the project and its group are persisted
 * in a single transaction.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabProjectSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabProjectSyncService.class);

    private static final String GET_PROJECT_DOCUMENT = "GetProject";
    private static final String GET_PROJECTS_BY_IDS_DOCUMENT = "GetProjectsByIds";
    private static final String PROJECT_GLOBAL_ID_PREFIX = "gid://gitlab/Project/";

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabProjectProcessor projectProcessor;
    private final GitLabGroupProcessor groupProcessor;
    private final GitLabSyncProperties gitLabProperties;
    private final IdentityProviderLookup identityProviders;
    private final GitLabProjectAdmission admission;
    private final GitLabCalls gitlab;
    private final RepositoryObservationStore observations;

    public GitLabProjectSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabProjectProcessor projectProcessor,
            GitLabGroupProcessor groupProcessor,
            GitLabSyncProperties gitLabProperties,
            IdentityProviderLookup identityProviders,
            GitLabProjectAdmission admission,
            GitLabCalls gitlab,
            RepositoryObservationStore observations) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.admission = admission;
        this.projectProcessor = projectProcessor;
        this.groupProcessor = groupProcessor;
        this.gitLabProperties = gitLabProperties;
        this.identityProviders = identityProviders;
        this.gitlab = gitlab;
        this.observations = observations;
    }

    private long resolveProviderId() {
        return identityProviders
                .findId(IdentityProviderType.GITLAB, gitlab.defaultServerUrl())
                .orElseThrow(() -> new IllegalStateException(
                        "IdentityProvider not found for type=GITLAB, serverUrl=" + gitlab.defaultServerUrl()));
    }

    /**
     * Syncs a single GitLab project by its full path.
     * <p>
     * Also syncs the parent group (if present) to ensure the Organization
     * entity exists before linking it to the Repository.
     *
     * @param scopeId         the workspace/scope ID for authentication
     * @param projectFullPath the full path of the project (e.g., {@code org/my-project})
     * @return the synced Repository entity, or empty if not found or on error
     */
    public Optional<Repository> syncProject(Long scopeId, @Nullable String projectFullPath) {
        if (projectFullPath == null || projectFullPath.isBlank()) {
            log.warn("Skipped project sync: reason=nullOrBlankProjectPath, scopeId={}", scopeId);
            return Optional.empty();
        }
        try {
            long providerId = resolveProviderId();
            var read = admission.captureConnection(scopeId, providerId).orElse(null);
            if (read == null) return Optional.empty();
            var metadata = admission.beginRepositoryReads(read);
            ClientGraphQlResponse response = query(
                    graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout()),
                    GET_PROJECT_DOCUMENT,
                    "fullPath",
                    projectFullPath,
                    "project " + sanitizeForLog(projectFullPath),
                    false);
            return Optional.ofNullable(response.field("project").toEntity(GitLabProjectResponse.class))
                    .flatMap(project -> admission.discover(
                            read,
                            extractEntityId(project.id()),
                            Objects.requireNonNull(project.fullPath()),
                            gitlab.defaultServerUrl(),
                            () -> persistProject(
                                            project, providerId, metadata.forRepository(extractEntityId(project.id())))
                                    .orElse(null)));
        } catch (GitLabSyncException e) {
            return Optional.empty();
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error(
                    "Failed to sync project: scopeId={}, projectPath={}", scopeId, sanitizeForLog(projectFullPath), e);
            return Optional.empty();
        }
    }

    /**
     * The project GitLab reports at {@code projectFullPath} to the workspace's own credential. Only reads: empty when
     * GitLab reports no such project, and a response GitLab could not give throws, so a caller can retry.
     */
    public Optional<GitLabProjectResponse> fetchProject(Long scopeId, String projectFullPath) {
        return fetchProject(
                graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout()), projectFullPath);
    }

    /**
     * As {@link #fetchProject(Long, String)}, with the access of the connection that the caller checked.
     */
    public Optional<GitLabProjectResponse> fetchProject(GitLabCalls.Access access, String projectFullPath) {
        return fetchProject(access.graphQl(gitLabProperties.graphqlTimeout()), projectFullPath);
    }

    private Optional<GitLabProjectResponse> fetchProject(HttpGraphQlClient client, String projectFullPath) {
        ClientGraphQlResponse response = query(
                client,
                GET_PROJECT_DOCUMENT,
                "fullPath",
                projectFullPath,
                "project " + sanitizeForLog(projectFullPath),
                true);
        return Optional.ofNullable(response.field("project").toEntity(GitLabProjectResponse.class));
    }

    /**
     * The project GitLab reports under {@code nativeId} to the workspace's own credential, whatever its path is now.
     * Only reads, like {@link #fetchProject}.
     */
    public Optional<GitLabProjectResponse> fetchProjectById(Long scopeId, long nativeId) {
        String globalId = PROJECT_GLOBAL_ID_PREFIX + nativeId;
        ClientGraphQlResponse response = query(
                graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout()),
                GET_PROJECTS_BY_IDS_DOCUMENT,
                "ids",
                List.of(globalId),
                "project " + nativeId,
                true);
        if (response.field("projects.nodes").getValue() == null) {
            throw new GitLabSyncException("GitLab did not list project " + nativeId);
        }
        return response.field("projects.nodes").toEntityList(GitLabProjectResponse.class).stream()
                .filter(project -> globalId.equals(project.id()))
                .findFirst();
    }

    /** Checks whether the configured instance reports a project-specific miss without a workspace credential. */
    public boolean isPublicProjectMissing(long nativeId) {
        String origin = ScmOrigin.of(gitlab.defaultServerUrl()).orElseThrow();
        try {
            gitlab.withoutToken(origin).read(gitLabProperties.graphqlTimeout(), Void.class, "/projects/{id}", nativeId);
            return false;
        } catch (WebClientResponseException e) {
            var reply = ProviderReply.classify(ProviderReply.signalOf(e), Instant.now());
            if (reply instanceof ProviderReply.AuthLost || reply instanceof ProviderReply.Forbidden) return false;
            if (!(reply instanceof ProviderReply.NotFound)) throw e;
            MediaType type = e.getHeaders().getContentType();
            if (type == null || !MediaType.APPLICATION_JSON.isCompatibleWith(type)) return false;
            JsonNode error = e.getResponseBodyAs(JsonNode.class);
            return error != null
                    && error.path("message").isString()
                    && "404 Project Not Found".equals(error.path("message").asString());
        }
    }

    /** A project can show its issues, its merge requests or its files to its members only, also when everyone may open it. */
    public void syncFeatureAccess(long scopeId, ProjectRead read) {
        Instant askedAt = observations.databaseTime();
        FeatureLevels levels;
        try {
            levels = GitLabReadTarget.access(gitlab, scopeId)
                    .read(gitLabProperties.graphqlTimeout(), FeatureLevels.class, "/projects/{id}", read.nativeId())
                    .getBody();
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.info(
                    "Could not refresh project feature access: projectId={}, error={}",
                    read.nativeId(),
                    e.getClass().getSimpleName());
            return;
        }
        // Keep the last observation on a failed read without advancing its expiry.
        if (levels == null || !Objects.equals(levels.id(), read.nativeId())) return;
        admission.runWrite(
                read,
                () -> observations.featureAccess(
                        read.repositoryId(),
                        level(levels.issues()),
                        level(levels.mergeRequests()),
                        level(levels.files()),
                        askedAt));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record FeatureLevels(
            @Nullable Long id,
            @JsonProperty("issues_access_level") @Nullable String issues,

            @JsonProperty("merge_requests_access_level") @Nullable
            String mergeRequests,

            @JsonProperty("repository_access_level") @Nullable
            String files) {}

    private static Repository.@Nullable FeatureAccess level(@Nullable String reported) {
        return switch (reported) {
            case "enabled" -> Repository.FeatureAccess.ENABLED;
            case "private" -> Repository.FeatureAccess.PRIVATE;
            case "disabled" -> Repository.FeatureAccess.DISABLED;
            case null, default -> null;
        };
    }

    /** Rechecks an unavailable monitor during scheduled sync, independent of webhook delivery order. */
    public void recheckPublicAccess(ProjectRead read, ReadersRead metadata) {
        if (metadata.credential() == null
                || !Objects.equals(metadata.syncTargetId(), read.monitorId())
                || identityProviders
                        .findId(
                                IdentityProviderType.GITLAB,
                                ScmOrigin.of(gitlab.defaultServerUrl()).orElseThrow())
                        .filter(id -> id == read.connection().providerId())
                        .isEmpty()
                || !observations.isPublic(read.repositoryId())) return;
        Instant checkedAt = observations.databaseTime();
        try {
            if (!isPublicProjectMissing(read.nativeId())) return;
        } catch (RuntimeException e) {
            log.info(
                    "Public project check unavailable during scheduled sync: projectId={}, error={}",
                    read.nativeId(),
                    e.getClass().getSimpleName());
            return;
        }
        admission.runWrite(read, () -> {
            var current = admission.beginRepositoryReads(read.connection()).forRepository(read.nativeId());
            if (Objects.equals(metadata.credential(), current.credential())
                    && Objects.equals(metadata.syncTargetId(), current.syncTargetId())) {
                observations.restrictPublicAccess(read.connection().providerId(), read.repositoryId(), checkedAt);
            }
        });
    }

    /** Stores {@code project} and its group as GitLab reported them, in the caller's transaction when there is one. */
    public Optional<Repository> persistProject(GitLabProjectResponse project, ReadersRead read) {
        return persistProject(project, resolveProviderId(), read);
    }

    /** Keeps a fetched project on the caller's provider, including self-hosted GitLab instances. */
    public Optional<Repository> persistProject(GitLabProjectResponse project, long providerId, ReadersRead read) {
        Long organization = null;
        GitLabGroupResponse groupData = project.group();
        if (groupData != null) {
            organization = groupProcessor.processId(groupData, providerId);
            if (organization == null) {
                log.warn(
                        "Skipped project sync: reason=groupProcessingFailed, projectPath={}",
                        sanitizeForLog(project.fullPath()));
                return Optional.empty();
            }
        }
        Result result = projectProcessor.processGraphQlResponse(project, organization, providerId, read);
        Repository repository = result != null && result.applied() ? result.repository() : null;
        if (repository != null) {
            log.info(
                    "Synced project: repoId={}, projectPath={}",
                    repository.getId(),
                    sanitizeForLog(project.fullPath()));
        }
        return Optional.ofNullable(repository);
    }

    /**
     * Runs {@code document}. A {@code complete} read also refuses a partial answer, whose errored field would otherwise
     * read as an absent project.
     */
    private ClientGraphQlResponse query(
            HttpGraphQlClient client, String document, String name, Object value, String context, boolean complete) {
        // An HTTP error answers the whole request, so it says nothing about this project.
        ClientGraphQlResponse response =
                ScmGraphQlRead.execute(client.documentName(document).variable(name, value));
        var handled = complete && response != null && !response.getErrors().isEmpty()
                ? new GitLabGraphQlResponseHandler.HandleResult(
                        GitLabGraphQlResponseHandler.HandleResult.Action.ABORT, responseHandler.errorIn(response))
                : responseHandler.handle(response, context, log);
        if (response != null
                && (handled.reply() instanceof ProviderReply.NotFound
                        || handled.reply() instanceof ProviderReply.Forbidden)) {
            boolean single = GET_PROJECT_DOCUMENT.equals(document);
            Object projectData =
                    response.field(single ? "project" : "projects.nodes").getValue();
            var refusal = ProviderReply.classify(
                    ProviderReply.graphQlSignal(response, null, error -> {
                        var path = error.getParsedPath();
                        return !path.isEmpty()
                                && !(single
                                        ? path.equals(List.of("project"))
                                        : path.equals(List.of("projects"))
                                                || path.equals(List.of("projects", "nodes")));
                    }),
                    Instant.now());
            if ((refusal instanceof ProviderReply.NotFound || refusal instanceof ProviderReply.Forbidden)
                    && (projectData == null || (projectData instanceof List<?> projects && projects.isEmpty()))) {
                throw new RepositoryNotFoundOnGitProviderException(context);
            }
        }
        if (handled.action() != GitLabGraphQlResponseHandler.HandleResult.Action.CONTINUE
                || (complete && !Objects.requireNonNull(response).getErrors().isEmpty())) {
            throw new GitLabSyncException("Invalid GraphQL response");
        }
        return Objects.requireNonNull(response);
    }
}
