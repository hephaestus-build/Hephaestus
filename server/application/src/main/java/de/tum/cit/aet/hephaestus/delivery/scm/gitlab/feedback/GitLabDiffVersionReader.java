package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabMrResolver.GRAPHQL_TIMEOUT;
import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiffVersionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
class GitLabDiffVersionReader implements ScmDiffVersionSource {
    private static final Logger log = LoggerFactory.getLogger(GitLabDiffVersionReader.class);
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 50;
    private final GitLabTokenService tokens;
    private final WebClient client;

    GitLabDiffVersionReader(GitLabTokenService tokens, GitLabWebClients builder) {
        this.tokens = tokens;
        client = builder.builder()
                .codecs(config -> config.defaultCodecs().maxInMemorySize(16 * 1024 * 1024))
                .build();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Version capture(long workspaceId, String projectPath, int number, String base, String head) {
        try {
            var mr = new GitLabMrResolver.MrCoordinates(projectPath, number);
            return find(workspaceId, access(workspaceId), mr, base, head);
        } catch (FeedbackDeliveryException e) {
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "GitLab diff version unavailable", e);
        }
    }

    // Only the reviewed version can prove a line unpositionable; any other answer stops before a write.
    GitLabDiffPositions.Version read(
            long workspaceId, ServerAccess access, GitLabMrResolver.MrCoordinates mr, ItemVersion pinned) {
        var version = find(
                workspaceId, access, mr, Objects.requireNonNull(pinned.baseVersion()), ScmVersion.reviewedHead(pinned));
        try {
            var detail = get(workspaceId, access, versionsUrl(access, mr) + "/" + version.id())
                    .bodyToMono(GitLabDiffPositions.Version.class)
                    .block(GRAPHQL_TIMEOUT);
            var diffs = detail == null ? null : detail.diffs();
            if (detail == null
                    || detail.id() != version.id()
                    || !version.head().equals(detail.head())
                    || !version.base().equals(detail.base())
                    || !Objects.equals(version.start(), detail.start())
                    || diffs == null
                    || diffs.stream().anyMatch(Objects::isNull))
                throw new FeedbackDeliveryException("A GitLab diff version was not read completely");
            return detail;
        } catch (FeedbackDeliveryException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new FeedbackDeliveryException("GitLab diff version could not be read", e);
        }
    }

    private ServerAccess access(long workspaceId) {
        try {
            return tokens.access(workspaceId);
        } catch (RuntimeException e) {
            throw new FeedbackDeliveryException("The GitLab connection could not be read", e);
        }
    }

    private static String versionsUrl(ServerAccess access, GitLabMrResolver.MrCoordinates mr) {
        return mergeRequestApi(access.serverUrl(), mr) + "/versions";
    }

    private Version find(
            long workspaceId, ServerAccess access, GitLabMrResolver.MrCoordinates mr, String base, String head) {
        String root = versionsUrl(access, mr);
        try {
            for (int page = 1; page <= MAX_PAGES; page++) {
                var versions = get(workspaceId, access, root + "?per_page=" + PAGE_SIZE + "&page=" + page)
                        .bodyToMono(new ParameterizedTypeReference<List<GitLabDiffPositions.@Nullable Version>>() {})
                        .block(GRAPHQL_TIMEOUT);
                if (versions == null) throw new FeedbackDeliveryException("GitLab diff versions returned no answer");
                for (var version : versions) {
                    if (version == null) throw new FeedbackDeliveryException("A GitLab diff version was not read");
                    if (!head.equals(version.head()) || !base.equals(version.base())) continue;
                    if (version.id() <= 0) throw new FeedbackDeliveryException("A GitLab diff version has no id");
                    if (!GitLabDiffPositions.validSha(version.start()))
                        throw new FeedbackDeliveryException("A GitLab diff version has no valid start SHA");
                    return new Version(version.id(), base, Objects.requireNonNull(version.start()), head);
                }
                if (versions.size() < PAGE_SIZE) {
                    log.warn(
                            "GitLab has no diff version for the reviewed pair: workspaceId={}, project={}, iid={}",
                            workspaceId,
                            sanitizeForLog(mr.projectPath()),
                            mr.iid());
                    throw new FeedbackDeliveryException("GitLab has no diff version for the reviewed pair");
                }
            }
        } catch (FeedbackDeliveryException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new FeedbackDeliveryException("GitLab diff versions could not be read", e);
        }
        throw new FeedbackDeliveryException("GitLab diff version pagination did not reach its end");
    }

    // One encoding of the merge request's REST address serves every GitLab feedback call.
    static String mergeRequestApi(String serverUrl, GitLabMrResolver.MrCoordinates mr) {
        return projectApi(serverUrl, mr) + "/merge_requests/" + mr.iid();
    }

    static String issueApi(String serverUrl, GitLabMrResolver.MrCoordinates issue) {
        return projectApi(serverUrl, issue) + "/issues/" + issue.iid();
    }

    private static String projectApi(String serverUrl, GitLabMrResolver.MrCoordinates item) {
        return serverUrl.replaceAll("/+$", "") + "/api/v4/projects/"
                + URLEncoder.encode(item.projectPath(), StandardCharsets.UTF_8);
    }

    private WebClient.ResponseSpec get(long workspaceId, ServerAccess access, String url) {
        return client.get()
                .uri(URI.create(url))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + access.token())
                .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, workspaceId)
                .retrieve();
    }
}
