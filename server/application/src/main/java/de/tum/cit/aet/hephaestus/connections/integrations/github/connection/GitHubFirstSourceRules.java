package de.tum.cit.aet.hephaestus.connections.integrations.github.connection;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.FirstSourceRules;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * An organization or a person on github.com, read with a token. The GitHub App does not come this way: an installation
 * creates its workspace itself.
 */
@Component
@RequiredArgsConstructor
class GitHubFirstSourceRules implements FirstSourceRules {

    private final AccountIdentityQuery accounts;
    private final GitHubProperties settings;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    /** A person starts with the App, so its installation page is the setup. */
    @Override
    public List<String> setupUrls() {
        return settings.app().offeredInstallationUrl().stream().toList();
    }

    @Override
    public String serverUrl(@Nullable String requested) {
        String only = GitHubTokenCheck.SERVER_URL;
        if (requested != null
                && !requested.isBlank()
                && ScmOrigin.serverUrl(requested).filter(only::equals).isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Hephaestus reads GitHub only from " + only + ". Use that server address.");
        }
        return only;
    }

    /** The link proves the person. Sign-in records it, while only a sync mirrors the actor. */
    @Override
    public void requireLinkedPerson(@Nullable String requested) {
        var accountId = SecurityUtils.getCurrentAccountId();
        if (accountId.isEmpty()
                || accounts.linkedServers(accountId.get(), IdentityProviderType.GITHUB)
                        .isEmpty()) {
            throw new AccessForbiddenException("Connect your GitHub account before you create a GitHub workspace.");
        }
    }

    @Override
    public boolean findsAccountById() {
        return false;
    }

    @Override
    public boolean choosesRepositories() {
        return false;
    }
}
