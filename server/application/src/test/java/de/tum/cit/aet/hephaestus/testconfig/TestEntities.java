package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.Commit;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import org.jspecify.annotations.Nullable;

/**
 * Object-mother for the owned JPA {@code @Entity} POJOs used across unit tests. Constructing the
 * real object (these all carry Lombok {@code @NoArgsConstructor + @Setter}) is cheaper and more
 * faithful than mocking it: a stubbed getter tests the stub. {@code scripts/check-test-faults.ts} refuses a mock of one.
 *
 * <p>Each factory sets only the minimal identifying fields. Tests that need more should set
 * additional fields on the returned instance directly — the entity is fully mutable.
 */
public final class TestEntities {

    private TestEntities() {}

    /**
     * A {@link Repository} with id and {@code nameWithOwner} set.
     *
     * <p>Null arguments are skipped (the field's Lombok {@code @NonNull} setter rejects null);
     * leaving a field unset yields its natural default, which is what tests exercising the
     * "missing value" path want.
     */
    public static Repository repository(Long id, String nameWithOwner) {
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

    /** A {@link Repository} with id, {@code nameWithOwner} and {@code defaultBranch} set. */
    public static Repository repository(Long id, String nameWithOwner, @Nullable String defaultBranch) {
        Repository repo = repository(id, nameWithOwner);
        if (defaultBranch != null) {
            repo.setDefaultBranch(defaultBranch);
        }
        return repo;
    }

    /** An {@link Organization} with id and {@code login} set. */
    public static Organization organization(Long id, String login) {
        Organization org = new Organization();
        org.setId(id);
        org.setLogin(login);
        return org;
    }

    /** A {@link Commit} with id and {@code sha} set. */
    public static Commit commit(Long id, String sha) {
        Commit commit = new Commit();
        commit.setId(id);
        commit.setSha(sha);
        return commit;
    }

    /** A {@link PullRequest} with id, {@code number} and {@code title} set. */
    public static PullRequest pullRequest(Long id, int number, String title) {
        PullRequest pr = new PullRequest();
        pr.setId(id);
        pr.setNumber(number);
        pr.setTitle(title);
        return pr;
    }

    /** A {@link Workspace} with id set. */
    public static Workspace workspace(Long id) {
        Workspace ws = new Workspace();
        ws.setId(id);
        return ws;
    }

    /** A {@link Workspace} with id and {@code workspaceSlug} set. */
    public static Workspace workspace(Long id, String slug) {
        Workspace ws = workspace(id);
        ws.setWorkspaceSlug(slug);
        return ws;
    }

    /**
     * A persistable {@link Workspace} (no id; all NOT NULL columns populated) for integration tests
     * that save the entity. Status defaults to ACTIVE.
     */
    public static Workspace activeWorkspace(String slug) {
        Workspace ws = new Workspace();
        ws.setWorkspaceSlug(slug);
        ws.setDisplayName("Workspace " + slug);
        ws.setAccountLogin(slug + "-org");
        ws.setAccountType(AccountType.ORG);
        ws.resume();
        return ws;
    }

    /** A {@link IdentityProvider} with id and {@code type} set. */
    public static IdentityProvider gitProvider(Long id, IdentityProviderType type) {
        IdentityProvider provider = new IdentityProvider();
        provider.setId(id);
        provider.setType(type);
        return provider;
    }
}
