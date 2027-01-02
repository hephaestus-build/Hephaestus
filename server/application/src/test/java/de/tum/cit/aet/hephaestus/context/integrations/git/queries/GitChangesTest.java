package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.ChangePage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmCaptureContributors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.TreeFormatter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitChangesTest extends BaseUnitTest {
    @Test
    void shouldKeepThePatchOfOneVerifiedCommitSeparateFromTheWholeChange(@TempDir Path directory) throws Exception {
        var key = new RepositoryKey(1, 2);
        var git = new GitRepositoryManager(
                new GitRepositoryProperties(true, 1, 1L << 30, 1L << 30),
                new GitRepositoryLockManager(),
                new FabricLayout(directory.resolve("fabric").toString()),
                GitTransportFixtures.guarded(),
                new SimpleMeterRegistry());
        var remote = directory.resolve("source");
        var writer = new PersonIdent("Writer", "writer@example.org");
        String base;
        String first;
        String head;
        try (var source = Git.init().setDirectory(remote.toFile()).call()) {
            GitTestFixtures.disableSigning(source.getRepository());
            base = write(source, writer, "Base");
            first = write(source, writer, "First");
            head = write(source, writer, "Second");
        }
        git.ensureRepository(key, remote.toString(), null);
        var authors = mock(ScmCaptureContributors.class);
        var changes = new GitChanges(git, mock(), mock(), authors, new GitDiff(git));
        var one = new PersonIdentity(3, "42", null);
        var two = new PersonIdentity(3, "43", null);
        when(authors.changeAuthors(new PreparedReview(key, first, base))).thenReturn(Optional.of(Set.of(one)));
        when(authors.changeAuthors(new PreparedReview(key, head, first))).thenReturn(Optional.of(Set.of(two)));
        when(authors.changeAuthors(new PreparedReview(key, head, base))).thenReturn(Optional.of(Set.of(one, two)));
        var earlier = new Change(base, first);
        var later = new Change(first, head);
        for (var provider : Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB)) {
            var change = new GitChanges.Change(new Receiver(1, 4), provider, 2, "org/project", 7, base, head, Set.of());
            var kind = provider.equals(IntegrationKind.GITHUB)
                    ? ItemKind.GITHUB_PULL_REQUEST
                    : ItemKind.GITLAB_MERGE_REQUEST;
            var files = Address.item(kind, "54").parts(PartType.CHANGED_FILE);
            var file = files.part(PartType.CHANGED_FILE, "notes");
            var whole = ChangePage.capture(() -> {
                var old = file.at(earlier.version());
                var recent = file.at(later.version());
                assertThat(changes.open(change, old)).isEqualTo(Gap.UNAVAILABLE);
                assertThat(changes.open(change, old, later)).isEqualTo(Gap.UNAVAILABLE);
                var page =
                        changes.search(change, new Search(files.at(earlier.version()), "", new Page(0, 10)), earlier);
                assertThat(page.items()).containsExactly(old);
                var left = (Content) changes.open(change, old, earlier);
                assertThat(left.writers()).containsExactly(one);
                assertThat(left.value().parts().getFirst().content())
                        .contains("-Base", "+First")
                        .doesNotContain("Second");
                var right = (Content) changes.open(change, recent, later);
                assertThat(right.writers()).containsExactly(two);
                assertThat(right.value().parts().getFirst().content())
                        .contains("-First", "+Second")
                        .doesNotContain("Base");
                return (Content) changes.open(change, file.at(head));
            });
            assertThat(whole.writers()).containsExactlyInAnyOrder(one, two);
            assertThat(whole.value().parts().getFirst().content())
                    .contains("-Base", "+Second")
                    .doesNotContain("First");
        }
    }

    private static String write(Git git, PersonIdent writer, String line) throws Exception {
        Files.writeString(git.getRepository().getWorkTree().toPath().resolve("notes"), line + "\n");
        git.add().addFilepattern("notes").call();
        return git.commit()
                .setMessage(line)
                .setAuthor(writer)
                .setCommitter(writer)
                .call()
                .name();
    }

    @Test
    void opensBeyondBothProviderLimitsAndChecksTheAuthorsOfTheExactRange(@TempDir Path directory) throws Exception {
        var key = new RepositoryKey(1, 2);
        var git = new GitRepositoryManager(
                new GitRepositoryProperties(true, 1, 1L << 30, 1L << 30),
                new GitRepositoryLockManager(),
                new FabricLayout(directory.resolve("fabric").toString()),
                GitTransportFixtures.guarded(),
                new SimpleMeterRegistry());
        var remote = directory.resolve("source");
        var person = new PersonIdent("Writer", "writer@example.org");
        String base;
        String head;
        try (var source = Git.init().setDirectory(remote.toFile()).call();
                var insert = source.getRepository().newObjectInserter()) {
            GitTestFixtures.disableSigning(source.getRepository());
            var first = source.commit()
                    .setAllowEmpty(true)
                    .setMessage("Base")
                    .setAuthor(person)
                    .setCommitter(person)
                    .call();
            base = first.name();
            var tree = new TreeFormatter();
            var text = insert.insert(Constants.OBJ_BLOB, "line\n".getBytes(StandardCharsets.UTF_8));
            for (int i = 10000; i <= 13000; i++) tree.append("path-" + i, FileMode.REGULAR_FILE, text);
            tree.append("picture", FileMode.REGULAR_FILE, insert.insert(Constants.OBJ_BLOB, new byte[] {0, 1}));
            var next = new CommitBuilder();
            next.setParentId(first);
            next.setTreeId(insert.insert(tree));
            next.setMessage("Many files");
            next.setAuthor(person);
            next.setCommitter(person);
            var id = insert.insert(next);
            insert.flush();
            var ref = source.getRepository().updateRef(Constants.HEAD);
            ref.setNewObjectId(id);
            ref.update();
            head = id.name();
        }
        git.ensureRepository(key, remote.toString(), null);
        var authors = mock(ScmCaptureContributors.class);
        var changes = new GitChanges(git, mock(), mock(), authors, new GitDiff(git));
        var primary = new PersonIdentity(3, "45", null);
        var contributor = new PersonIdentity(3, "46", null);
        var range = new PreparedReview(key, head, base);
        when(authors.changeAuthors(range)).thenReturn(Optional.of(Set.of(contributor)));
        for (var provider : Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB)) {
            var change = new GitChanges.Change(
                    new Receiver(1, 4), provider, 2, "org/project", 7, base, head, Set.of(primary));
            var kind = provider.equals(IntegrationKind.GITHUB)
                    ? ItemKind.GITHUB_PULL_REQUEST
                    : ItemKind.GITLAB_MERGE_REQUEST;
            var root = Address.item(kind, "54").at(head).parts(PartType.CHANGED_FILE);
            var last = ChangePage.capture(() -> {
                var unpinned = root.now();
                assertThat(changes.search(change, new Search(unpinned, "path", new Page(3000, 100)))
                                .gap())
                        .contains(Gap.INCOMPLETE);
                var page = changes.search(change, new Search(root, "", new Page(3000, 100)));
                assertThat(page.completeAt()).contains(head);
                assertThat(page.items())
                        .extracting(Address::partKey)
                        .containsExactly(Optional.of("path-13000"), Optional.of("picture"));
                var path = page.items().getFirst();
                var opened = (Content) changes.open(change, path);
                assertThat(opened.value().parts().getFirst().content()).isEqualTo("@@ -0,0 +1 @@\n+line\n");
                assertThat(opened.writers()).containsExactlyInAnyOrder(primary, contributor);
                var picture = (Content) changes.open(change, page.items().getLast());
                var binary = picture.value().parts().getFirst();
                assertThat(binary.fields()).containsEntry("binary", "true");
                assertThat(binary.content()).isEmpty();
                assertThat(changes.open(change, path.at(base))).isEqualTo(Gap.UNAVAILABLE);
                return path;
            });
            // A change has two ends, so a changed file is cited with its base and its head.
            assertThat(last.version()).contains(new Change(base, head).version());
            assertThat(last.itemVersion()).contains(head);
        }
        verify(authors, times(2)).changeAuthors(range);
        when(authors.changeAuthors(range)).thenReturn(Optional.empty());
        var change = new GitChanges.Change(
                new Receiver(1, 4), IntegrationKind.GITHUB, 2, "org/project", 7, base, head, Set.of(primary));
        var file = Address.item(ItemKind.GITHUB_PULL_REQUEST, "54").at(head).part(PartType.CHANGED_FILE, "path-10000");
        assertThat(changes.open(change, file)).isEqualTo(Gap.REFUSED);
        assertThat(changes.search(change, new Search(file.parts(PartType.CHANGED_FILE), "", new Page(0, 100)))
                        .gap())
                .contains(Gap.REFUSED);
    }
}
