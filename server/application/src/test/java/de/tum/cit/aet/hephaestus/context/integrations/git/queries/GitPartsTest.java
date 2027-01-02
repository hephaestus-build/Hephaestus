package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitFileChange.ChangeType;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitPartsTest extends BaseUnitTest {

    @TempDir
    Path root;

    @Test
    void shouldLeaveAFailedLookupIncompleteAndReadOnlyAConfirmedUnlinkedAuthorWithoutAByline() {
        var key = new RepositoryKey(1, 2);
        String base = "b".repeat(40);
        String sha = "a".repeat(40);
        var commit = new CommitDetails(
                sha,
                "Subject",
                null,
                "Name in clone",
                "hidden@example.org",
                Instant.EPOCH,
                "Committer",
                "other@example.org",
                Instant.EPOCH,
                0,
                0,
                0,
                List.of(),
                List.of(base),
                "Subject");
        var git = mock(GitRepositoryManager.class);
        when(git.isEnabled()).thenReturn(true);
        doAnswer(call -> {
                    Consumer<CommitDetails> accept = call.getArgument(3);
                    accept.accept(commit);
                    return null;
                })
                .when(git)
                .forEachCommitBetween(eq(key), eq(base), eq(sha), any());
        var authors = mock(GitCommitAuthors.class);
        var reader = new GitCommits(git, authors, new GitDiff(git));
        var range = new GitCommits.Range(key, base, sha);
        var address = Address.item("github.pull_request", "3").at(sha).parts(PartType.COMMIT);
        var other = new PersonIdentity(1, "7", null);
        when(authors.authors(key, List.of(commit)))
                .thenReturn(Map.of())
                .thenReturn(Map.of(sha, new GitCommitAuthors.Authors(null, Set.of())))
                .thenReturn(Map.of(sha, new GitCommitAuthors.Authors(null, Set.of(other))))
                .thenReturn(Map.of(sha, new GitCommitAuthors.Authors(other, Set.of(other))));

        assertThat(reader.open(range, address)).isEqualTo(Gap.INCOMPLETE);
        var noAccount = (Content) reader.open(range, address);
        assertThat(noAccount.gap()).isEmpty();
        assertThat(noAccount.writers()).isEmpty();
        var part = noAccount.value().parts().getFirst();
        assertThat(part.by()).isNull();
        assertThat(part.content()).isEqualTo("Subject");
        assertThat(part.fields()).containsOnly(Map.entry("parentCount", "1"), Map.entry("firstParent", "b".repeat(40)));
        var coAuthor = (Content) reader.open(range, address);
        assertThat(coAuthor.writers()).containsExactly(other);
        var linked = (Content) reader.open(range, address);
        assertThat(linked.writers()).containsExactly(other);
        assertThat(Objects.requireNonNull(linked.value().parts().getFirst().by())
                        .writer())
                .isEqualTo(other);
    }

    @Test
    void aCommitHasItsOwnPatchOnlyWhenThatFieldIsReadAndAMergeHasNone(@TempDir Path directory) throws Exception {
        var key = new RepositoryKey(1, 2);
        var git = new GitRepositoryManager(
                new GitRepositoryProperties(true, 1, 1L << 30, 1L << 30),
                new GitRepositoryLockManager(),
                new FabricLayout(directory.resolve("fabric").toString()),
                GitTransportFixtures.guarded(),
                new SimpleMeterRegistry());
        var remote = directory.resolve("source");
        String base;
        String first;
        String second;
        String large;
        String head;
        try (var source = Git.init().setDirectory(remote.toFile()).call()) {
            GitTestFixtures.disableSigning(source.getRepository());
            base = write(source, "Base");
            first = write(source, "First");
            var main = source.getRepository().getBranch();
            source.checkout().setCreateBranch(true).setName("other").call();
            var other = source.commit().setAllowEmpty(true).setMessage("Other").call();
            source.checkout().setName(main).call();
            second = write(source, "Second");
            large = write(source, "x".repeat(40_000));
            head = source.merge()
                    .include(other)
                    .setMessage("Merge")
                    .call()
                    .getNewHead()
                    .name();
        }
        git.ensureRepository(key, remote.toString(), null);
        var writer = new PersonIdentity(3, "42", null);
        var authors = mock(GitCommitAuthors.class);
        when(authors.authors(eq(key), any())).thenAnswer(call -> {
            List<CommitDetails> commits = call.getArgument(1);
            return commits.stream()
                    .collect(Collectors.toMap(
                            CommitDetails::sha, commit -> new GitCommitAuthors.Authors(writer, Set.of(writer))));
        });
        var reader = new GitCommits(git, authors, new GitDiff(git));
        var range = new GitCommits.Range(key, base, head);
        var item = Address.item("github.pull_request", "3").at(head);

        assertThat(fields(reader, range, item.part(PartType.COMMIT, second))).doesNotContainKey("patch");
        assertThat(fields(reader, range, item.part(PartType.COMMIT, first).field("patch")))
                .containsEntry("patch", "modify notes\n@@ -1 +1 @@\n-Base\n+First\n");
        assertThat(fields(reader, range, item.part(PartType.COMMIT, second).field("patch")))
                .containsEntry("patch", "modify notes\n@@ -1 +1 @@\n-First\n+Second\n");
        assertThat(fields(reader, range, item.part(PartType.COMMIT, head).field("patch")))
                .doesNotContainKey("patch");
        assertThat(reader.open(range, item.part(PartType.COMMIT, large).field("patch")))
                .isEqualTo(Gap.TOO_LARGE);
        assertThat(reader.open(range, item.part(PartType.COMMIT, base).field("patch")))
                .as("a commit that is not in the change")
                .isEqualTo(Gap.UNAVAILABLE);
    }

    private static Map<String, String> fields(GitCommits reader, GitCommits.Range range, Address address) {
        var opened = (Content) reader.open(range, address);
        assertThat(opened.writers()).hasSize(1);
        return opened.value().parts().getFirst().fields();
    }

    private static String write(Git git, String line) throws Exception {
        Files.writeString(git.getRepository().getWorkTree().toPath().resolve("notes"), line + "\n");
        git.add().addFilepattern("notes").call();
        return git.commit()
                .setMessage("Write")
                .setAuthor("Writer", "writer@example.org")
                .setCommitter("Writer", "writer@example.org")
                .call()
                .name();
    }

    @Test
    void aDifferentReviewerInvalidatesTheSearchHitEvenWhenTheWordsMatch() {
        var address = Address.item("github.pull_request", "3").parts(PartType.REVIEW);
        var first = approval(new PersonIdentity(1, "reviewer", null));
        var page = new Page(0, 5);
        var hit = first.search(new Search(address, "APPROVED", page)).items().getFirst();
        assertThat(first.open(hit)).isInstanceOf(Content.class);
        assertThat(first.search(new Search(address, "reviewer", page)).items()).isEmpty();
        var original = (Content) first.open(address);
        for (var replacement : List.of(new PersonIdentity(1, "other", null), new PersonIdentity(2, "reviewer", null))) {
            var changed = approval(replacement);
            assertThat(changed.open(hit)).isEqualTo(Gap.UNAVAILABLE);
            assertThat(changed.open(address.at(original.value().version()))).isEqualTo(Gap.UNAVAILABLE);
        }
    }

    @Test
    void anIncompleteListSaysWhatItCanLackOnlyForTheWholeType() {
        var item = Address.item("github.pull_request", "3");
        var decision = new ItemContent.Part(PartType.REVIEW, "decision", "-", ItemContent.Format.TEXT, "")
                .by(new PersonIdentity(1, "reviewer", null), null, Instant.EPOCH);
        var list = PartList.lacking(List.of(decision), "earlier decisions").digested(item);
        var whole = (Content) list.open(item.parts(PartType.REVIEW));
        assertThat(whole.gap()).contains(Gap.INCOMPLETE);
        assertThat(whole.missing()).contains("earlier decisions");
        var one = (Content) list.open(item.part(PartType.REVIEW, "decision"));
        assertThat(one.gap()).isEmpty();
        assertThat(one.missing()).isEmpty();
        assertThatThrownBy(() ->
                        new PartList(List.of(decision), Map.of(), Map.of(), Optional.empty(), Optional.of("more")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static PartList approval(PersonIdentity writer) {
        var decision = new ItemContent.Part(PartType.REVIEW, "decision", "-", ItemContent.Format.TEXT, "")
                .fields(Map.of("state", "APPROVED"))
                .by(writer, null, Instant.EPOCH);
        return new PartList(List.of(decision), Optional.empty()).digested(Address.item("github.pull_request", "3"));
    }

    @Test
    void opensAndSearchesOnlyThePinnedTreeWithoutFollowingLinks() throws Exception {
        try (var repository = Git.init().setDirectory(root.toFile()).call()) {
            GitTestFixtures.disableSigning(repository.getRepository());
            Files.writeString(root.resolve("a.java"), "class A {}\n");
            Files.write(root.resolve("latin1.txt"), new byte[] {'n', (byte) 0xE4, 'h', '\n'});
            Files.write(root.resolve("logo.png"), new byte[] {0, 1, 2});
            var picture = Base64.getDecoder()
                    .decode(
                            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
            Files.write(root.resolve("pixel.png"), picture);
            var large = Arrays.copyOf(picture, ItemParts.MAX_IMAGE_BYTES + 1);
            Files.write(root.resolve("large.png"), large);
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
            when(manager.isEnabled()).thenReturn(true);
            var files = new GitFiles(manager);
            var tree = new GitFiles.Tree(key, commit, Set.of());
            var address = Address.item("github.pull_request", "3").at(commit).parts(PartType.FILE);
            var matches = files.search(tree, new Search(address, "class a", new Page(0, 10)));
            assertThat(matches.gap()).contains(Gap.INCOMPLETE);
            assertThat(matches.items()).hasSize(1);
            var file = matches.items().getFirst();
            assertThat(file.partKey()).contains("a.java");
            assertThat(file.location()).contains(Location.lines(Location.Side.NEW, 1, 1));
            var read = (Content) files.open(tree, file);
            assertThat(read.value().parts().getFirst().content()).isEqualTo("class A {}\n");
            assertThat(files.open(tree, file.at("0".repeat(40)))).isEqualTo(Gap.UNAVAILABLE);
            assertThat(files.open(tree, address)).isEqualTo(Gap.UNSUPPORTED);
            var pixel = address.part(PartType.FILE, "pixel.png");
            var image = (Content) files.open(tree, pixel);
            assertThat(image.value().parts().getFirst().format()).isEqualTo(ItemContent.Format.IMAGE);
            assertThat(((ItemParts.Image) files.image(tree, pixel)).bytes()).isEqualTo(picture);
            assertThat(files.image(tree, pixel.at("0".repeat(40)))).isEqualTo(Gap.UNAVAILABLE);
            assertThat(files.image(tree, file)).isEqualTo(Gap.UNSUPPORTED);
            var oversized = address.part(PartType.FILE, "large.png");
            assertThat(files.image(tree, oversized)).isEqualTo(Gap.TOO_LARGE);
            assertThat(files.open(tree, oversized)).isEqualTo(Gap.TOO_LARGE);
            for (var entry : List.of("link.java", "logo.png", "latin1.txt")) {
                assertThat(files.open(tree, address.part(PartType.FILE, entry))).isEqualTo(Gap.UNSUPPORTED);
            }
            assertThat(files.search(tree, new Search(address, "later", new Page(0, 10)))
                            .items())
                    .isEmpty();
        }
    }

    @Test
    void theCommitsAndOneCommitShowTheSameRenameAndCounts() {
        var sha = "a".repeat(40);
        var rename = new CommitDetails.FileChange("after", ChangeType.RENAMED, 1, 2, 3, "before");
        var commit = new CommitDetails(
                sha,
                "Rename it",
                null,
                "A",
                "a@example.org",
                Instant.EPOCH,
                "B",
                "b@example.org",
                Instant.EPOCH,
                1,
                2,
                1,
                List.of(rename),
                List.of("b".repeat(40)),
                "Rename it");
        var writer = new PersonIdentity(1, "7", null);
        var contributor = new PersonIdentity(1, "8", null);
        var commits = new PartList(
                List.of(GitCommits.part(commit, sha, writer)),
                Map.of(sha, Set.of(writer, contributor)),
                Optional.empty());
        var root = Address.item("gitlab.merge_request", "4").at(sha).parts(PartType.COMMIT);
        var all = (Content) commits.open(root, root.version());
        assertThat(all.value().parts()).singleElement().satisfies(part -> {
            assertThat(part.ref()).isEqualTo(ItemContent.PartRef.of(PartType.COMMIT, sha));
            assertThat(part.content()).isEqualTo("Rename it");
            assertThat(part.fields())
                    .containsOnly(
                            Map.entry("parentCount", "1"),
                            Map.entry("firstParent", "b".repeat(40)),
                            Map.entry("files", "after +1 -2 from before"));
            var by = Objects.requireNonNull(part.by());
            assertThat(by.writer()).isEqualTo(writer);
            assertThat(by.time()).isEqualTo(Instant.EPOCH);
        });
        var found = commits.search(new Search(root, "before", new Page(0, 10)), root.version());
        assertThat(found.completeAt()).contains(sha);
        var one = (Content) commits.open(found.items().getFirst(), root.version());
        assertThat(all.writers()).containsExactlyInAnyOrder(writer, contributor);
        assertThat(one.writers()).isEqualTo(all.writers());
        assertThat(one.value().parts()).isEqualTo(all.value().parts());
        assertThat(commits.open(root.at("different"), root.version())).isEqualTo(Gap.UNAVAILABLE);
    }
}
