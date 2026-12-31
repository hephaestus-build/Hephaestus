package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PinnedParks;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScmGitTreeTest extends BaseUnitTest {
    private static final int BIG = 2 * 1024 * 1024;

    @TempDir
    Path root;

    @Test
    void shouldListEveryPathOfTheCommitAndSayWhyATextCannotBeRead() throws Exception {
        try (var repository = Git.init().setDirectory(root.toFile()).call()) {
            GitTestFixtures.disableSigning(repository.getRepository());
            Files.writeString(root.resolve("a.java"), "class A {}\n");
            Files.writeString(root.resolve("schema.graphql"), "a".repeat(BIG + 1));
            Files.writeString(root.resolve("huge.sql"), "a".repeat(ScmGitTree.MAX_READ_BYTES + 1));
            Files.write(root.resolve("latin1.txt"), new byte[] {'n', (byte) 0xE4, 'h', '\n'});
            Files.write(root.resolve("large.bin"), new byte[BIG + 1]);
            Files.write(root.resolve("logo.png"), new byte[] {0, 1, 2});
            Files.createSymbolicLink(root.resolve("link.java"), Path.of("a.java"));
            repository.add().addFilepattern(".").call();
            String commit = repository
                    .commit()
                    .setSign(false)
                    .setMessage("fixture")
                    .setAuthor("Test", "test@example.org")
                    .setCommitter("Test", "test@example.org")
                    .call()
                    .name();
            Files.writeString(root.resolve("later.java"), "class Later {}\n");
            var key = new RepositoryKey(1, 2);
            var manager = mock(GitRepositoryManager.class);
            when(manager.read(eq(key), any())).thenAnswer(call -> {
                GitRepositoryManager.MirrorRead<?> operation = call.getArgument(1);
                return operation.apply(repository.getRepository());
            });
            var files = new ScmGitTree(manager).files(key, commit);

            assertThat(files.list())
                    .extracting(
                            SourceOperations.TreeFile::path,
                            SourceOperations.TreeFile::holdsText,
                            SourceOperations.TreeFile::unreadable)
                    .containsExactly(
                            tuple("a.java", true, null),
                            tuple("huge.sql", true, "larger than 32 MB"),
                            tuple("large.bin", false, "binary file"),
                            tuple("latin1.txt", true, null),
                            tuple("link.java", false, "symbolic link"),
                            tuple("logo.png", false, "binary file"),
                            tuple("schema.graphql", true, null));
            assertThat(files.text(files.list().getFirst())).isEqualTo("class A {}\n");
            assertThat(files.text(files.list().get(3))).isNull();
            assertThat(files.text(files.list().getLast())).hasSize(BIG + 1);
        }
    }

    /** Captures run on virtual threads; no park while the tree is read may pin one to its carrier. */
    @Test
    void shouldReadAPinnedTreeWithoutPinningTheVirtualThreadThatAsks() throws Exception {
        String commit = "a".repeat(40);
        var key = new RepositoryKey(1, 2);
        var manager = mock(GitRepositoryManager.class);
        when(manager.read(eq(key), any())).thenAnswer(read -> {
            Thread.sleep(50); // NOPMD - the repository read is slow on purpose, which the test observes
            return List.<SourceOperations.TreeFile>of();
        });
        var tree = new ScmGitTree(manager);

        assertThat(PinnedParks.during(() -> tree.files(key, commit)))
                .as("pinned parks while the tree was read")
                .isEmpty();
    }
}
