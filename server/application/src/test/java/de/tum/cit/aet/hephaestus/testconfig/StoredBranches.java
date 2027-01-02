package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.PersonIdent;
import org.springframework.jdbc.core.JdbcTemplate;

/** A branch with one commit, in the local copy of a repository and in its commit rows. */
public class StoredBranches {
    private final GitRepositoryManager git;
    private final JdbcTemplate jdbc;

    StoredBranches(GitRepositoryManager git, @FixtureSql.Rows JdbcTemplate jdbc) {
        this.git = git;
        this.jdbc = jdbc;
    }

    public record Branch(String base, String head) {}

    /** The commit adds a file with one line. {@code remote} is an empty directory. */
    public Branch commit(Path remote, long workspace, long repository, long author, String file) {
        var writer = new PersonIdent("reader", "reader@example.com");
        String base;
        String head;
        try (var upstream = Git.init()
                .setInitialBranch("main")
                .setDirectory(remote.toFile())
                .call()) {
            GitTestFixtures.disableSigning(upstream.getRepository());
            base = upstream.commit()
                    .setMessage("Base")
                    .setAllowEmpty(true)
                    .setAuthor(writer)
                    .setCommitter(writer)
                    .call()
                    .name();
            upstream.checkout().setCreateBranch(true).setName("topic").call();
            Files.writeString(remote.resolve(file), "Retry the export once.\n");
            upstream.add().addFilepattern(file).call();
            head = upstream.commit()
                    .setMessage("Retry the export")
                    .setAuthor(writer)
                    .setCommitter(writer)
                    .call()
                    .name();
        } catch (GitAPIException | IOException failure) {
            throw new IllegalStateException(failure);
        }
        git.ensureRepository(
                new RepositoryKey(workspace, repository), remote.toUri().toString(), null);
        long commit = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO git.commit(repository_id, sha, message, authored_at, committed_at, additions, deletions,
                    changed_files)
                VALUES (?, ?, 'Retry the export', now() - interval '1 day', now() - interval '1 day', 1, 0, 1) RETURNING id
                """, Long.class, repository, head));
        var actors = new GitActorRows(jdbc);
        long actor = actors.add(commit, "AUTHOR", author, writer.getName(), writer.getEmailAddress());
        actors.act(actor, commit, "COMMITTER");
        return new Branch(base, head);
    }
}
