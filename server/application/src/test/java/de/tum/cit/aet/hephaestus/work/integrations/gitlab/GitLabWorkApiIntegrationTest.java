package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.scm.RepositoryWorkContract;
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
        return Set.of(
                TYPES,
                "/work/gitlab/merge-requests",
                "/work/gitlab/issues",
                "/work/gitlab/insights",
                "/work/gitlab/projects");
    }
}
