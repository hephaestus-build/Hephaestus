package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.GitCredential;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCloneUrl;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettingsRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryCheckoutException;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryCheckouts;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Checkouts of a monitored repository for a reader that must not hold the Git credential. The workspace sees the
 * repository only when {@link ReviewRepositoryPreparer#permittedRepositories} names it and no team hides it from
 * contributions. The credential goes only to {@link GitRepositoryManager}; the checkout has no remote and no credential.
 *
 * <p>Not {@code @Transactional}: each read is one repository call with its own read-only transaction, so no database
 * connection is held while Git fetches.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmRepositoryCheckouts implements RepositoryCheckouts {
    static final String NOT_VISIBLE = "Repository is not visible to this workspace";

    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}|[0-9a-f]{64}");

    private final GitRepositoryManager git;
    private final GitTreeSnapshots snapshots;
    private final ReviewRepositoryPreparer preparer;
    private final GitCredentials credentials;
    private final PullRequestRepository pullRequests;
    private final WorkspaceTeamRepositorySettingsRepository teamRepositorySettings;
    private final IntegrationManifestRegistry manifests;

    /** What the Git calls need. */
    private record Remote(RepositoryKey key, String cloneUrl, IntegrationKind kind, GitCredential credential) {}

    @Override
    public boolean enabled() {
        return git.isEnabled();
    }

    @Override
    public Checkout checkout(
            long workspaceId, String repository, String ref, @Nullable String base, BooleanSupplier abandoned) {
        var matches = preparer.permittedRepositories(workspaceId).stream()
                .filter(row -> row.path().equals(repository))
                .toList();
        if (matches.size() != 1) throw notVisible();
        return checkoutProject(workspaceId, matches.getFirst(), ref, base, abandoned);
    }

    Checkout checkoutProject(
            long workspaceId,
            ReviewRepositoryPreparer.CheckoutRepository project,
            String ref,
            @Nullable String base,
            BooleanSupplier abandoned) {
        var remote = remote(workspaceId, project);
        try {
            // Checked again once the mirror's lock is taken: a reader that stopped waiting fetches nothing.
            git.ensureRepository(remote.key(), remote.cloneUrl(), remote.credential(), abandoned);
            String head = resolve(remote, ref);
            @Nullable String baseSha = base == null ? null : resolve(remote, base);
            if (abandoned.getAsBoolean())
                throw new CancellationException("The reader stopped waiting for the checkout");
            // Only the head, the base and their history: no other branch, tag or review ref of the mirror.
            GitTreeSnapshots.GitTreeSnapshot snapshot =
                    snapshots.readOriginalSnapshot(remote.key(), head, baseSha == null ? List.of() : List.of(baseSha));
            try {
                if (baseSha != null && !holds(snapshot.stagingDir(), baseSha))
                    throw new RepositoryCheckoutException(
                            RepositoryCheckoutException.Code.REF_NOT_FOUND, "Base is not reachable from the checkout");
                name(snapshot.stagingDir(), ref, head);
                if (base != null && baseSha != null) name(snapshot.stagingDir(), base, baseSha);
                keepOnlyBranches(snapshot.stagingDir());
            } catch (RuntimeException e) {
                snapshot.close();
                throw e;
            }
            return new ScmCheckout(project.path(), head, baseSha, snapshot);
        } catch (GitRepositoryManager.GitOperationException e) {
            throw new RepositoryCheckoutException(
                    RepositoryCheckoutException.Code.MIRROR_UNAVAILABLE, "Repository mirror is unavailable", e);
        }
    }

    private Remote remote(long workspaceId, ReviewRepositoryPreparer.CheckoutRepository repository) {
        if (!preparer.permittedRepositories(workspaceId).contains(repository)
                || teamRepositorySettings
                        .findHiddenRepositoryIdsByWorkspace(workspaceId)
                        .contains(repository.id())) throw notVisible();
        if (!git.isEnabled()) throw unavailable("Git mirrors are disabled");
        String cloneUrl = GitCloneUrl.of(repository.serverUrl(), repository.path())
                .orElseThrow(() -> unavailable("SCM server is unavailable"));
        try {
            var credential = credentials
                    .find(workspaceId, repository.connectionId(), repository.kind(), cloneUrl)
                    .orElseThrow(() -> unavailable("SCM credentials are unavailable"));
            return new Remote(new RepositoryKey(workspaceId, repository.id()), cloneUrl, repository.kind(), credential);
        } catch (RepositoryFetchException e) {
            throw new RepositoryCheckoutException(
                    RepositoryCheckoutException.Code.MIRROR_UNAVAILABLE, "The SCM gave no access token now", e);
        }
    }

    private static RepositoryCheckoutException notVisible() {
        return new RepositoryCheckoutException(RepositoryCheckoutException.Code.REPOSITORY_NOT_VISIBLE, NOT_VISIBLE);
    }

    /** A commit id, a review of this repository's provider, a branch, then a tag. */
    private String resolve(Remote remote, String ref) {
        String sha = ref.toLowerCase(Locale.ROOT);
        if (COMMIT.matcher(sha).matches()) {
            if (git.commitExists(remote.key(), sha)) return sha;
            throw refNotFound();
        }
        var review = ScmManifest.find(manifests, remote.kind()).flatMap(adapter -> adapter.reviewNumber(ref));
        if (review.isPresent()) return reviewHead(remote, review.get());
        String branch = git.resolveBranchHead(remote.key(), ref);
        if (branch != null) return branch;
        String tag = git.resolveTag(remote.key(), ref);
        if (tag != null) return tag;
        throw refNotFound();
    }

    /** The stored head of the review; a mirror without it fetches the provider's review ref, as a review does. */
    private String reviewHead(Remote remote, int number) {
        String head = pullRequests
                .findByRepositoryIdAndNumber(remote.key().repositoryId(), number)
                .filter(pullRequest -> pullRequest.getDeletedAt() == null)
                .flatMap(pullRequest -> Optional.ofNullable(pullRequest.getHeadRefOid()))
                .orElseThrow(ScmRepositoryCheckouts::refNotFound);
        if (!git.commitExists(remote.key(), head)) {
            credentials
                    .reviewHead(remote.kind(), number)
                    .ifPresent(ref ->
                            git.fetchRemoteCommit(remote.key(), remote.cloneUrl(), ref, head, remote.credential()));
        }
        if (!git.commitExists(remote.key(), head)) throw refNotFound();
        return head;
    }

    /**
     * Gives the commit the name the program asked for, as a local branch of the checkout, so {@code git diff master...}
     * works there as in the developer's clone. A commit id needs no name, and a name the checkout already has stays.
     */
    private static void name(Path checkout, String ref, String sha) {
        if (COMMIT.matcher(ref).matches() || !Repository.isValidRefName(Constants.R_HEADS + ref)) return;
        try (var repository = new FileRepositoryBuilder()
                .setGitDir(checkout.resolve(Constants.DOT_GIT).toFile())
                .setMustExist(true)
                .build()) {
            if (repository.exactRef(Constants.R_HEADS + ref) != null) return;
            var update = repository.updateRef(Constants.R_HEADS + ref);
            update.setNewObjectId(ObjectId.fromString(sha));
            update.setForceUpdate(true);
            update.update();
        } catch (IOException e) {
            throw new GitRepositoryManager.GitOperationException("Cannot name the checked-out commit", e);
        }
    }

    /** Deletes every ref but the local branches named above: the snapshot pins its commits under review refs. */
    private static void keepOnlyBranches(Path checkout) {
        try (var repository = new FileRepositoryBuilder()
                .setGitDir(checkout.resolve(Constants.DOT_GIT).toFile())
                .setMustExist(true)
                .build()) {
            for (var other : repository.getRefDatabase().getRefs()) {
                if (other.getName().startsWith(Constants.R_HEADS)
                        || other.getName().equals(Constants.HEAD)) continue;
                var delete = repository.updateRef(other.getName());
                delete.setForceUpdate(true);
                delete.delete();
            }
        } catch (IOException e) {
            throw new GitRepositoryManager.GitOperationException("Cannot clean the checkout's refs", e);
        }
    }

    /** The checkout copies only what its branches, tags and head reach; a base on none of them is absent. */
    private static boolean holds(Path checkout, String sha) {
        try (var repository = new FileRepositoryBuilder()
                .setGitDir(checkout.resolve(Constants.DOT_GIT).toFile())
                .setMustExist(true)
                .build()) {
            return repository.getObjectDatabase().has(ObjectId.fromString(sha));
        } catch (IOException e) {
            throw new GitRepositoryManager.GitOperationException("Cannot read the checkout", e);
        }
    }

    private static RepositoryCheckoutException refNotFound() {
        return new RepositoryCheckoutException(
                RepositoryCheckoutException.Code.REF_NOT_FOUND, "Ref does not resolve to a commit");
    }

    private static RepositoryCheckoutException unavailable(String message) {
        return new RepositoryCheckoutException(RepositoryCheckoutException.Code.MIRROR_UNAVAILABLE, message);
    }

    private record ScmCheckout(
            String repository, String head, @Nullable String base, GitTreeSnapshots.GitTreeSnapshot snapshot)
            implements Checkout {
        @Override
        public Path directory() {
            return snapshot.stagingDir();
        }

        @Override
        public void close() {
            snapshot.close();
        }
    }
}
