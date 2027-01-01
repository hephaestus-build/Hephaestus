package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.RepositoryWorkContract;
import java.util.List;
import java.util.Set;

class GitLabWorkApiIntegrationTest extends RepositoryWorkContract {
    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    protected IdentityProvider provider() {
        return ensureGitLabProvider();
    }

    @Override
    protected List<Type> types() {
        return List.of(
                new Type("gitlab.merge_request", "/work/gitlab/merge-requests", true),
                new Type("gitlab.issue", "/work/gitlab/issues", true));
    }

    @Override
    protected Noun noun() {
        return new Noun("/work/gitlab/projects", "project", "projectId");
    }

    @Override
    protected Set<String> missing() {
        return Set.of();
    }
}
