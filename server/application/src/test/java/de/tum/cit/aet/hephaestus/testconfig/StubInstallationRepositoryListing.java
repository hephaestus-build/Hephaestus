package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubApp;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongFunction;
import org.springframework.context.annotation.Primary;

/** Answers for GitHub, so that no test asks it which repositories an installation reaches. */
@Primary
public class StubInstallationRepositoryListing extends InstallationRepositoryListing {

    /** By the test that gave the answer. */
    private final Map<String, LongFunction<List<InstallationRepository>>> answers = new ConcurrentHashMap<>();

    public StubInstallationRepositoryListing(GitHubApp app, GitHubCalls calls, GitHubExceptionClassifier failures) {
        super(app, calls, failures);
    }

    public void returns(List<InstallationRepository> repositories) {
        var captured = List.copyOf(repositories);
        answers(ignored -> captured);
    }

    public void reset() {
        answers.remove(CurrentTest.id());
    }

    public void answers(LongFunction<List<InstallationRepository>> response) {
        answers.put(CurrentTest.id(), response);
    }

    @Override
    public List<InstallationRepository> enumerate(long installationId) {
        var answer = answers.get(CurrentTest.id());
        return answer == null ? List.of() : answer.apply(installationId);
    }
}
