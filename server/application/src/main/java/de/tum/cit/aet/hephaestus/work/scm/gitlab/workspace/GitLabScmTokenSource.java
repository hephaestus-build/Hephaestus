package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenSource;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

/**
 * {@link ScmTokenSource} for GitLab — exposes the PAT bound to a workspace's active
 * GitLab connection plus the server URL that the connection stores.
 *
 * <p>Wraps {@link GitLabTokenService} so cross-module callers (agent context preparation)
 * don't need to import the GitLab service directly. {@link ConditionalOnBean} gates this
 * impl on the GitLab service existing — under the webhook-only runtime role the GitLab
 * stack is disabled and this bean simply doesn't register.
 */
@Component
@ConditionalOnBean(GitLabTokenService.class)
public class GitLabScmTokenSource implements ScmTokenSource {

    private final SourceConnections sources;
    private final GitLabTokenService gitLabTokenService;

    public GitLabScmTokenSource(SourceConnections sources, GitLabTokenService gitLabTokenService) {
        this.sources = sources;
        this.gitLabTokenService = gitLabTokenService;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Optional<String> accessToken(long scopeId, String cloneUrl) {
        var access = gitLabTokenService.access(scopeId);
        var origin = ScmOrigin.of(cloneUrl);
        return origin.isPresent() && origin.equals(ScmOrigin.of(access.serverUrl()))
                ? Optional.of(access.token())
                : Optional.empty();
    }

    @Override
    public Optional<String> serverUrl(long scopeId) {
        return sources.findActive(scopeId, kind())
                .map(SourceConnection::serverUrl)
                .map(gitLabTokenService::serverUrlOf);
    }

    @Override
    public Optional<String> reviewHeadRef(long pullRequestNumber) {
        return pullRequestNumber > 0
                ? Optional.of("refs/merge-requests/" + pullRequestNumber + "/head")
                : Optional.empty();
    }
}
