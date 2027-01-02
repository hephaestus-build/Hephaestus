package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryListing;
import java.util.List;
import java.util.function.LongFunction;
import org.springframework.context.annotation.Primary;

/** Answers for GitHub, so that no test asks it which repositories an installation reaches. */
@Primary
public class StubInstallationRepositoryListing extends InstallationRepositoryListing {

    private LongFunction<List<InstallationRepository>> response = ignored -> List.of();

    public StubInstallationRepositoryListing(GitHubApp app, GitHubCalls calls, GitHubExceptionClassifier failures) {
        super(app, calls, failures);
    }

    public void returns(List<InstallationRepository> repositories) {
        var captured = List.copyOf(repositories);
        this.response = ignored -> captured;
    }

    public void reset() {
        response = ignored -> List.of();
    }

    public void answers(LongFunction<List<InstallationRepository>> response) {
        this.response = response;
    }

    @Override
    public List<InstallationRepository> enumerate(long installationId) {
        return response.apply(installationId);
    }
}
