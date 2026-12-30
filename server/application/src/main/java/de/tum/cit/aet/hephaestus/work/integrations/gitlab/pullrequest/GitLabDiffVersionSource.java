package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiffVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiffVersionSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
class GitLabDiffVersionSource implements ScmDiffVersionSource {
    private static final Logger log = LoggerFactory.getLogger(GitLabDiffVersionSource.class);
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 50;
    private static final String VERSIONS = "/projects/{project}/merge_requests/{iid}/versions";
    private final GitLabCalls gitlab;
    private final ActiveConnections sources;

    GitLabDiffVersionSource(GitLabCalls gitlab, ActiveConnections sources) {
        this.sources = sources;
        this.gitlab = gitlab;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Entry(
            long id,
            @JsonProperty("base_commit_sha") @Nullable String base,
            @JsonProperty("start_commit_sha") @Nullable String start,
            @JsonProperty("head_commit_sha") @Nullable String head) {}

    @Override
    public ScmDiffVersion capture(
            long workspaceId, long connectionId, String projectPath, int number, String base, String head) {
        try {
            var source = sources.findForRequests(workspaceId, connectionId)
                    .filter(active -> kind().equals(active.kind()))
                    .orElseThrow();
            var access = gitlab.ofWorkspace(workspaceId, source.fencingToken());
            for (int page = 1; page <= MAX_PAGES; page++) {
                var versions = access.<List<@Nullable Entry>>read(
                                Duration.ofSeconds(15),
                                new ParameterizedTypeReference<>() {},
                                VERSIONS + "?per_page={size}&page={page}",
                                projectPath,
                                number,
                                PAGE_SIZE,
                                page)
                        .getBody();
                if (versions == null)
                    throw new ItemCaptureException(
                            ItemCaptureCode.SOURCE_NOT_READY, "GitLab diff versions returned no answer");
                for (var version : versions) {
                    if (version == null)
                        throw new ItemCaptureException(
                                ItemCaptureCode.SOURCE_NOT_READY, "A GitLab diff version was not read");
                    if (!head.equals(version.head()) || !base.equals(version.base())) continue;
                    if (version.id() <= 0)
                        throw new ItemCaptureException(
                                ItemCaptureCode.SOURCE_NOT_READY, "A GitLab diff version has no id");
                    var start = version.start();
                    if (start == null || !start.matches("[0-9a-f]{40}|[0-9a-f]{64}"))
                        throw new ItemCaptureException(
                                ItemCaptureCode.SOURCE_NOT_READY, "A GitLab diff version has no valid start SHA");
                    return new ScmDiffVersion(version.id(), base, start, head);
                }
                if (versions.size() < PAGE_SIZE) {
                    log.warn(
                            "GitLab has no diff version for the reviewed pair: workspaceId={}, project={}, iid={}",
                            workspaceId,
                            sanitizeForLog(projectPath),
                            number);
                    throw new ItemCaptureException(
                            ItemCaptureCode.SOURCE_NOT_READY, "GitLab has no diff version for the reviewed pair");
                }
            }
        } catch (ItemCaptureException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "GitLab diff version unavailable", e);
        }
        throw new ItemCaptureException(
                ItemCaptureCode.SOURCE_NOT_READY, "GitLab diff version pagination did not reach its end");
    }
}
