package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.work.integrations.github.organization.Organization;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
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
}
