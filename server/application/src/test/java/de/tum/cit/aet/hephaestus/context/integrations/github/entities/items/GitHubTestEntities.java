package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore.Observation;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** GitHub's stored classes for unit tests, with only the fields that identify them. */
public final class GitHubTestEntities {

    private GitHubTestEntities() {}

    public static Repository repository(Long id, @Nullable String nameWithOwner) {
        Repository repo = new Repository();
        repo.setId(id);
        if (nameWithOwner != null) {
            repo.setNameWithOwner(nameWithOwner);
            if (nameWithOwner.contains("/")) {
                repo.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
            }
        }
        return repo;
    }

    public static Repository repository(Long id, @Nullable String nameWithOwner, @Nullable String defaultBranch) {
        Repository repo = repository(id, nameWithOwner);
        if (defaultBranch != null) {
            repo.setDefaultBranch(defaultBranch);
        }
        return repo;
    }

    public static Organization organization(Long id, String login) {
        Organization org = new Organization();
        org.setId(id);
        org.setLogin(login);
        return org;
    }

    public static PullRequest pullRequest(Long id, int number, String title) {
        PullRequest pr = new PullRequest();
        pr.setId(id);
        pr.setNumber(number);
        pr.setTitle(title);
        return pr;
    }

    /** Stores the answer of GitHub that the repository is public or private. */
    public static void confirm(RepositoryObservationStore store, ReadersRead read, boolean publicAnswer) {
        var visibility = publicAnswer ? Repository.Visibility.PUBLIC : Repository.Visibility.PRIVATE;
        store.observe(read, Observation.read(read, visibility, Map.of()));
    }

    /** The issue or pull request as the reader of its discussion names it. */
    public static ScmDiscussionSource.Target target(GitHubWork work) {
        var repository = work.getRepository();
        return new ScmDiscussionSource.Target(
                work.getId(),
                work.getNumber(),
                work.isPullRequest(),
                repository.getNameWithOwner(),
                repository.getId());
    }
}
