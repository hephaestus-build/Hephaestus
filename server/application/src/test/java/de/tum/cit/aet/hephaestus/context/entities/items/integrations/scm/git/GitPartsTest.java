package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitFileChange.ChangeType;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitPartsTest extends BaseUnitTest {

    @TempDir
    Path root;

    @Test
    void aDifferentReviewerInvalidatesTheSearchHitEvenWhenTheWordsMatch() {
        var address = new Address("github.pull_request", "3", "reviews", Optional.empty(), Optional.empty());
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

    private static ItemMembers approval(PersonIdentity writer) {
        var field = new ItemContent.Part("state", ItemContent.Kind.TEXT, "APPROVED", List.of());
        var decision =
                new ItemMembers.Member("decision", List.of(field), Set.of(writer)).authored(writer, Instant.EPOCH);
        return new ItemMembers(List.of(decision), Optional.empty());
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
            var address = new Address("github.pull_request", "3", "repository", Optional.empty(), Optional.of(commit));
            var matches = files.search(tree, new Search(address, "class a", new Page(0, 10)));
            assertThat(matches.gap()).contains(Gap.INCOMPLETE);
            assertThat(matches.items()).hasSize(1);
            var file = matches.items().getFirst();
            assertThat(file.member()).contains("a.java");
            var read = (Content) files.open(tree, file);
            assertThat(read.value().parts().getFirst().content()).isEqualTo("class A {}\n");
            assertThat(files.open(tree, file.at("0".repeat(40)))).isEqualTo(Gap.UNAVAILABLE);
            assertThat(files.open(tree, address)).isEqualTo(Gap.UNSUPPORTED);
            var pixel = new Address(
                    address.kind(), address.item(), "repository", Optional.of("pixel.png"), address.version());
            var image = (Content) files.open(tree, pixel);
            assertThat(image.value().parts().getFirst().kind()).isEqualTo(ItemContent.Kind.IMAGE);
            assertThat(((ItemParts.Image) files.image(tree, pixel)).bytes()).isEqualTo(picture);
            assertThat(files.image(tree, pixel.at("0".repeat(40)))).isEqualTo(Gap.UNAVAILABLE);
            assertThat(files.image(tree, file)).isEqualTo(Gap.UNSUPPORTED);
            var oversized = new Address(
                    address.kind(), address.item(), "repository", Optional.of("large.png"), address.version());
            assertThat(files.image(tree, oversized)).isEqualTo(Gap.TOO_LARGE);
            assertThat(files.open(tree, oversized)).isEqualTo(Gap.TOO_LARGE);
            for (var entry : List.of("link.java", "logo.png", "latin1.txt")) {
                var member = new Address(
                        address.kind(), address.item(), address.part(), Optional.of(entry), address.version());
                assertThat(files.open(tree, member)).isEqualTo(Gap.UNSUPPORTED);
            }
            assertThat(files.search(tree, new Search(address, "later", new Page(0, 10)))
                            .items())
                    .isEmpty();
        }
    }

    @Test
    void wholeCommitAndOneMemberExposeTheSameRenameAndCounts() {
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
        var members = new ItemMembers(
                List.of(GitCommits.member(commit, writer, Set.of(writer, contributor))), Optional.empty());
        var root = new Address("gitlab.merge_request", "4", "commits", Optional.empty(), Optional.of(sha));
        var all = (Content) members.open(root, root.version());
        assertThat(all.value().parts()).extracting(part -> part.place()).contains(sha + ":file:0:previousPath");
        var found = members.search(new Search(root, "before", new Page(0, 10)), root.version());
        assertThat(found.completeAt()).contains(sha);
        var one = (Content) members.open(found.items().getFirst(), root.version());
        assertThat(all.writers()).containsExactlyInAnyOrder(writer, contributor);
        var byline = all.value().parts().getFirst().byline();
        assertThat(byline).isNotNull();
        assertThat(Objects.requireNonNull(byline).writer()).isEqualTo(writer);
        assertThat(one.value().parts()).allMatch(field -> Objects.equals(byline, field.byline()));
        assertThat(one.value().parts())
                .extracting(part -> part.content())
                .containsExactly(sha, "Rename it", "1", Instant.EPOCH.toString(), "after", "before", "1", "2");
        assertThat(members.open(root.at("different"), root.version())).isEqualTo(Gap.UNAVAILABLE);
    }
}
