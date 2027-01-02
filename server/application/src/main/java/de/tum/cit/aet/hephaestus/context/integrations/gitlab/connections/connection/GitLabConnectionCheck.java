package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheckDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer.Unanswered;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** GitLab lets a token read its own description. A token without that right is still asked whether GitLab accepts it. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabConnectionCheck implements ConnectionCheck {
    /** Comments and webhooks need it, and it includes each read. */
    private static final String SCOPE = "api";

    private static final Duration LIMIT = Duration.ofSeconds(10);

    private final GitLabClient gitlab;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Answer check(long workspaceId, long connectionId) {
        try {
            return new Answer.Known(read(workspaceId, connectionId));
        } catch (ConnectionEndedException ended) {
            var missing = new EntityNotFoundException("GitLab connection", connectionId);
            missing.initCause(ended);
            throw missing;
        } catch (RuntimeException failure) {
            return switch (GitLabTokenCheck.replyTo(failure)) {
                case ProviderReply.AuthLost _ -> new Answer.Known(ConnectionCheckDTO.refused());
                case ProviderReply.Throttled limited ->
                    new Answer.Unknown(new Unanswered("GitLab limits requests and did not answer", limited));
                default -> new Answer.Unknown(new Unanswered("GitLab did not answer about this connection"));
            };
        }
    }

    private ConnectionCheckDTO read(long workspaceId, long connectionId) {
        var access = gitlab.ofWorkspace(workspaceId, connectionId, ConnectionPurpose.WORK);
        Token token;
        try {
            token = access.read(LIMIT, Token.class, "/personal_access_tokens/self")
                    .getBody();
        } catch (RuntimeException failure) {
            var reply = GitLabTokenCheck.replyTo(failure);
            if (!(reply instanceof ProviderReply.Forbidden || reply instanceof ProviderReply.NotFound)) throw failure;
            access.read(LIMIT, User.class, "/user");
            return ConnectionCheckDTO.undescribed();
        }
        if (token == null) return ConnectionCheckDTO.undescribed();
        var scopes = token.scopes();
        boolean writes = scopes != null && scopes.contains(SCOPE);
        return new ConnectionCheckDTO(
                true,
                scopes == null ? null : writes ? List.of() : List.of(SCOPE),
                scopes == null ? null : writes,
                token.name(),
                null,
                token.expiresAt() == null
                        ? null
                        : token.expiresAt().atStartOfDay(ZoneOffset.UTC).toInstant(),
                token.lastUsedAt());
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Token(
            @Nullable String name,
            @Nullable List<String> scopes,
            @JsonProperty("expires_at") @Nullable LocalDate expiresAt,
            @JsonProperty("last_used_at") @Nullable Instant lastUsedAt) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record User(long id) {}
}
