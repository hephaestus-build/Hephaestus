package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabMrResolver.GRAPHQL_TIMEOUT;
import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiffVersionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
class GitLabDiffVersionReader implements ScmDiffVersionSource {
    private static final Logger log = LoggerFactory.getLogger(GitLabDiffVersionReader.class);
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 50;
    private static final String VERSIONS = "/projects/{project}/merge_requests/{iid}/versions";
    private final GitLabCalls gitlab;

    GitLabDiffVersionReader(GitLabCalls gitlab) {
        this.gitlab = gitlab;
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
            long workspaceId, GitLabCalls.Access access, GitLabMrResolver.MrCoordinates mr, ItemVersion pinned) {
        var version = find(
                workspaceId, access, mr, Objects.requireNonNull(pinned.baseVersion()), ScmVersion.reviewedHead(pinned));
        try {
            var detail = access.read(
                            GRAPHQL_TIMEOUT,
                            GitLabDiffPositions.Version.class,
                            VERSIONS + "/{version}",
                            mr.projectPath(),
                            mr.iid(),
                            version.id())
                    .getBody();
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

    private GitLabCalls.Access access(long workspaceId) {
        try {
            return gitlab.ofWorkspace(workspaceId);
        } catch (RuntimeException e) {
            throw new FeedbackDeliveryException("The GitLab connection could not be read", e);
        }
    }

    private Version find(
            long workspaceId, GitLabCalls.Access access, GitLabMrResolver.MrCoordinates mr, String base, String head) {
        try {
            for (int page = 1; page <= MAX_PAGES; page++) {
                var versions = access.<List<GitLabDiffPositions.@Nullable Version>>read(
                                GRAPHQL_TIMEOUT,
                                new ParameterizedTypeReference<>() {},
                                VERSIONS + "?per_page={size}&page={page}",
                                mr.projectPath(),
                                mr.iid(),
                                PAGE_SIZE,
                                page)
                        .getBody();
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
}
