package de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.FirstSourceRules;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** A GitLab group, read with a token. The workspace follows all of its projects, or only the chosen ones. */
@Component
@RequiredArgsConstructor
class GitLabFirstSourceRules implements FirstSourceRules {

    private final GitLabServers servers;
    private final AccountIdentityQuery accounts;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public List<String> setupUrls() {
        return servers.setupUrls();
    }

    @Override
    public String serverUrl(@Nullable String requested) {
        return servers.require(requested);
    }

    /**
     * The link proves the person's account on this server. Sign-in records it, while only a sync mirrors the actor, so
     * the first workspace has a link and no actor. Two links leave the owner ambiguous.
     */
    @Override
    public void requireLinkedPerson(@Nullable String requested) {
        var origin = ScmOrigin.of(servers.require(requested));
        long links = SecurityUtils.getCurrentAccountId().stream()
                .flatMap(accountId -> accounts.linkedServers(accountId, IdentityProviderType.GITLAB).stream())
                .filter(link -> ScmOrigin.serverUrl(link).equals(origin))
                .count();
        if (links != 1) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Connect exactly one GitLab account on this instance before you connect a group.");
        }
    }

    @Override
    public boolean findsAccountById() {
        return true;
    }

    @Override
    public boolean choosesRepositories() {
        return true;
    }
}
