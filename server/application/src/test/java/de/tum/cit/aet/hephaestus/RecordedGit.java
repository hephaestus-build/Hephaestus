package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.context.connections.integrations.GitCredential;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GuardedGitTransport;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.ResetCommand.ResetType;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;

/** Only the remote URL changes. The course fetches and reads real Git objects with the production mirror. */
@Primary
final class RecordedGit extends GitRepositoryManager {
    private final String origin;
    private final String local;
    final String base;
    final String head;
    /** What the author pushes later to the same branch. Until then, no ref of the remote names these commits. */
    final List<String> pushes;

    RecordedGit(
            GitRepositoryProperties properties,
            GitRepositoryLockManager locks,
            FabricLayout layout,
            GuardedGitTransport transports,
            MeterRegistry meters,
            @Value("${recording.git.origin}") String origin)
            throws IOException, GitAPIException {
        super(properties, locks, layout, transports, meters);
        this.origin = origin;
        var remote = layout.root().resolveSibling("remote");
        local = remote.toString();
        var author = new PersonIdent(
                "Writer",
                origin.startsWith("https://github.com/") ? "42+writer@users.noreply.github.com" : "writer@example.org");
        try (var source = Git.init()
                .setInitialBranch("main")
                .setDirectory(remote.toFile())
                .call()) {
            GitTestFixtures.disableSigning(source.getRepository());
            base = source.commit()
                    .setMessage("Base")
                    .setAllowEmpty(true)
                    .setAuthor(author)
                    .setCommitter(author)
                    .call()
                    .name();
            source.checkout().setCreateBranch(true).setName("limit").call();
            Files.writeString(remote.resolve("limits.ts"), "const limit = input || 10;\n");
            source.add().addFilepattern("limits.ts").call();
            head = source.commit()
                    .setMessage("Set the default limit")
                    .setAuthor(author)
                    .setCommitter(author)
                    .call()
                    .name();
            pushes = List.of(
                    push(source, author, "Say what the limit protects"), push(source, author, "Name the import job"));
            source.reset().setMode(ResetType.HARD).setRef(head).call();
        }
    }

    private static String push(Git source, PersonIdent author, String message) throws GitAPIException {
        return source.commit()
                .setMessage(message)
                .setAllowEmpty(true)
                .setAuthor(author)
                .setCommitter(author)
                .call()
                .name();
    }

    /** Moves the branch and the review ref of the change to a push that the remote already holds. */
    private synchronized void publish(String ref, String sha) {
        try (var source = Git.open(Path.of(local).toFile())) {
            source.reset().setMode(ResetType.HARD).setRef(sha).call();
            var review = source.getRepository().updateRef(ref);
            review.setNewObjectId(ObjectId.fromString(sha));
            review.forceUpdate();
        } catch (IOException | GitAPIException e) {
            throw new IllegalStateException("The recorded remote could not take the push", e);
        }
    }

    private String recording(String url) {
        if (!origin.equals(url)) throw new IllegalArgumentException("Unrecorded Git remote");
        return local;
    }

    @Override
    public void ensureRepository(RepositoryKey repository, String url, @Nullable GitCredential credential) {
        super.ensureRepository(repository, recording(url), null);
    }

    @Override
    public void ensureRepository(
            RepositoryKey repository, String url, @Nullable GitCredential credential, BooleanSupplier abandoned) {
        super.ensureRepository(repository, recording(url), null, abandoned);
    }

    @Override
    public boolean fetchRemoteCommit(
            RepositoryKey repository, String url, String ref, String sha, @Nullable GitCredential credential) {
        if (pushes.contains(sha)) publish(ref, sha);
        return super.fetchRemoteCommit(repository, recording(url), ref, sha, null);
    }
}
