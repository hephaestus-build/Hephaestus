package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ReplacementCredentialCheck;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Absent while GitLab is off on this server, so no token goes to GitLab then and the stored one stays. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
public class GitLabReplacementTokenCheck implements ReplacementCredentialCheck {

    private static final Logger log = LoggerFactory.getLogger(GitLabReplacementTokenCheck.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final ScmServerEndpointPolicy endpoints;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /**
     * The new token must read the group that the connection follows, on the connection's own server. The group is asked
     * for by its ID, so a group that was renamed on GitLab still accepts a new token.
     */
    @Override
    public void requireAccess(
            WorkspaceConnectionRef connection, @Nullable String serverUrl, @Nullable Long groupId, String token) {
        if (serverUrl == null || groupId == null) {
            throw new IllegalStateException("The GitLab connection has no group configuration.");
        }
        String server = serverUrl.replaceAll("/+$", "");
        GitLabTokenValidationService.@Nullable GitLabGroupResponse group;
        try {
            group = endpoints
                    .clientFor(server)
                    .get()
                    .uri(server + GitLabTokenValidationService.GROUP_IDENTITY_PATH, groupId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .bodyToMono(GitLabTokenValidationService.GitLabGroupResponse.class)
                    .block(REQUEST_TIMEOUT);
        } catch (WebClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "GitLab does not accept this token. Check that you copied all of it and that it has not expired.",
                        e);
            }
            if (status == 403 || status == 404) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "This token cannot read the GitLab group of this workspace. Use a token with access to that group.",
                        e);
            }
            log.warn(
                    "GitLab token replacement check failed: workspaceId={}, status={}",
                    connection.workspaceId(),
                    status);
            throw replacementUnconfirmed(e);
        } catch (RuntimeException e) {
            log.warn(
                    "GitLab token replacement check failed: workspaceId={}, error={}",
                    connection.workspaceId(),
                    e.getClass().getSimpleName());
            throw replacementUnconfirmed(e);
        }
        if (group == null || !groupId.equals(group.id())) throw replacementUnconfirmed(null);
    }

    private static ResponseStatusException replacementUnconfirmed(@Nullable RuntimeException cause) {
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "GitLab did not confirm this token, so Hephaestus kept the stored one. Try again in a moment.",
                cause);
    }
}
