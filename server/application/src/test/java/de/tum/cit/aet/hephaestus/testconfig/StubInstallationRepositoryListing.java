package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing;
import java.util.List;
import java.util.function.LongFunction;
import org.springframework.context.annotation.Primary;

/** Answers for GitHub, so that no test asks it which repositories an installation reaches. */
@Primary
public class StubInstallationRepositoryListing extends InstallationRepositoryListing {

    private LongFunction<List<InstallationRepository>> response = ignored -> List.of();

    public StubInstallationRepositoryListing(
            GitHubInstallationTokens installationTokens, GitHubCalls calls, GitHubExceptionClassifier failures) {
        super(installationTokens, calls, failures);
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
