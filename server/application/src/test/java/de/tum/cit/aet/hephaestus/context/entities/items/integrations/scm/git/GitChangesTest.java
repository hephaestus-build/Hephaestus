package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.ChangePage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmCaptureContributors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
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
        var changes = new GitChanges(git, mock(), mock(), authors);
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
            var root = new Address(kind, "54", "change", Optional.empty(), Optional.of(head));
            var last = ChangePage.capture(() -> {
                var unpinned = new Address(kind, "54", "change", Optional.empty(), Optional.empty());
                assertThat(changes.search(change, new Search(unpinned, "path", new Page(3000, 100)))
                                .gap())
                        .contains(Gap.INCOMPLETE);
                var page = changes.search(change, new Search(root, "", new Page(3000, 100)));
                assertThat(page.completeAt()).contains(head);
                assertThat(page.items())
                        .extracting(Address::member)
                        .containsExactly(Optional.of("path-13000"), Optional.of("picture"));
                var path = page.items().getFirst();
                var opened = (Content) changes.open(change, path);
                assertThat(opened.value().parts().getFirst().content()).isEqualTo("@@ -0,0 +1 @@\n+line\n");
                assertThat(opened.writers()).containsExactlyInAnyOrder(primary, contributor);
                assertThat(changes.open(change, page.items().getLast())).isEqualTo(Gap.INCOMPLETE);
                assertThat(changes.open(change, path.at(base))).isEqualTo(Gap.UNAVAILABLE);
                return path;
            });
            assertThat(last.version()).contains(head);
        }
        verify(authors, times(2)).changeAuthors(range);
        when(authors.changeAuthors(range)).thenReturn(Optional.empty());
        var change = new GitChanges.Change(
                new Receiver(1, 4), IntegrationKind.GITHUB, 2, "org/project", 7, base, head, Set.of(primary));
        var file =
                new Address(ItemKind.GITHUB_PULL_REQUEST, "54", "change", Optional.of("path-10000"), Optional.of(head));
        assertThat(changes.open(change, file)).isEqualTo(Gap.REFUSED);
        assertThat(changes.search(change, new Search(file, "", new Page(0, 100)))
                        .gap())
                .contains(Gap.REFUSED);
    }
}
