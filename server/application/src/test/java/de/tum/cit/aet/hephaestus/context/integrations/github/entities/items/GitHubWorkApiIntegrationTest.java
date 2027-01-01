package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.RepositoryWorkContract;
import java.util.List;
import java.util.Set;

class GitHubWorkApiIntegrationTest extends RepositoryWorkContract {
    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    protected IdentityProvider provider() {
        return ensureGitHubProvider();
    }

    @Override
    protected List<Type> types() {
        return List.of(
                new Type("github.pull_request", "/work/github/pull-requests", true),
                new Type("github.issue", "/work/github/issues", true));
    }

    @Override
    protected Noun noun() {
        return new Noun("/work/github/repositories", "repository", "repositoryId");
    }

    @Override
    protected Set<String> missing() {
        return Set.of();
    }
}
