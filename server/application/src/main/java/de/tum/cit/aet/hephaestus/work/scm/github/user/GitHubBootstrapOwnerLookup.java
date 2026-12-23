package de.tum.cit.aet.hephaestus.work.scm.github.user;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.work.spi.BootstrapOwnerLookup;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class GitHubBootstrapOwnerLookup implements BootstrapOwnerLookup {
    private static final Duration LONGEST_READ = Duration.ofSeconds(30);

    private final GitHubCalls calls;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Owner find(String serverUrl, String token, String account) {
        var user = calls.ofToken(token)
                .read(LONGEST_READ, GitHubAuthenticatedUserDTO.class, "/users/{login}", account)
                .getBody();
        if (user == null || user.id() == null) {
            throw new IllegalStateException("Failed to fetch GitHub user info for login '" + account + "'");
        }
        return new Owner(user.id(), user.login(), user.name(), user.avatarUrl(), user.htmlUrl(), null);
    }
}
