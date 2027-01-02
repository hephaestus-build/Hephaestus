package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.ReviewedDiff;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmLabelFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkChangesDTO;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("unit")
class ReviewedDiffTest {
    private final ScmLinks links = new ScmLinks(ScmLabelFixtures.manifests());
    private static final String BEFORE = "first\nold\n" + "gap\n".repeat(12) + "last\n";
    private static final String AFTER = "first\nnew\n" + "gap\n".repeat(12) + "tail\n";

    @Test
    void shouldReadOnlyChangesBetweenTheRequestedCommits(@TempDir Path directory) throws Exception {
        try (var git = Git.init().setDirectory(directory.toFile()).call()) {
            GitTestFixtures.disableSigning(git.getRepository());
            Files.writeString(directory.resolve("a"), BEFORE);
            Files.writeString(directory.resolve("b"), "removed\n");
            Files.writeString(directory.resolve("e"), BEFORE);
            git.add().addFilepattern(".").call();
            var before = git.commit()
                    .setMessage("before")
                    .setAuthor("Reader", "reader@example.invalid")
                    .setCommitter("Reader", "reader@example.invalid")
                    .call();
            Files.writeString(directory.resolve("a"), AFTER);
            git.rm().addFilepattern("b").call();
            git.rm().addFilepattern("e").call();
            Files.writeString(directory.resolve("f"), BEFORE);
            Files.writeString(directory.resolve("c"), "new\n");
            Files.write(directory.resolve("d"), new byte[] {0, 1});
            git.add().addFilepattern(".").call();
            var after = git.commit()
                    .setMessage("after")
                    .setAuthor("Reader", "reader@example.invalid")
                    .setCommitter("Reader", "reader@example.invalid")
                    .call();
            Files.writeString(directory.resolve("a"), "uncaptured");
            var changes = Objects.requireNonNull(
                    GitReviewedDiff.files(git.getRepository(), ProviderReference.UNAVAILABLE, before, after, links));
            assertThat(changes.partial()).isFalse();
            assertThat(changes.baseSha()).isEqualTo(before.name());
            assertThat(changes.headSha()).isEqualTo(after.name());
            assertThat(changes.files())
                    .extracting(WorkChangesDTO.WorkFileDTO::status)
                    .containsExactly("MODIFIED", "DELETED", "ADDED", "ADDED", "RENAMED");
            assertThat(changes.totalFiles()).isEqualTo(5);
            assertThat(changes.files().getLast().path()).isEqualTo("f");
            assertThat(changes.files().getLast().previousPath()).isEqualTo("e");
            assertThat(changes.files().getLast().lines()).isEmpty();
            var edit = changes.files().getFirst();
            assertThat(edit.additions()).isEqualTo(2);
            assertThat(edit.deletions()).isEqualTo(2);
            assertThat(edit.lines())
                    .extracting(line -> line.text())
                    .contains("new", "last", "tail")
                    .doesNotContain("uncaptured");
            assertThat(edit.binary()).isFalse();
            assertThat(edit.previousPath()).isNull();
            assertThat(edit.hunks())
                    .extracting(WorkChangesDTO.WorkHunkDTO::header, WorkChangesDTO.WorkHunkDTO::lines)
                    .containsExactly(tuple("@@ -1,7 +1,7 @@", 8), tuple("@@ -10,6 +10,6 @@", 7));
            assertThat(edit.lines()).hasSize(15);
            assertThat(changes.files().get(1).deletions()).isOne();
            assertThat(changes.files().get(2).additions()).isOne();
            assertThat(changes.files().get(3).additions()).isNull();
            assertThat(changes.files().get(3).partial()).isTrue();
            assertThat(changes.files().get(3).binary()).isTrue();
            var commits = GitReviewedDiff.commits(git.getRepository(), before, after, changes);
            assertThat(commits.totalCommits()).isOne();
            assertThat(commits.commits())
                    .singleElement()
                    .extracting(ReviewedDiff.CommitLine::sha, ReviewedDiff.CommitLine::title)
                    .containsExactly(after.name(), "after");
        }
    }

    @Test
    void shouldNotOpenAMirrorForARevokedOrWithheldChange() {
        var git = mock(GitRepositoryManager.class);
        var authors = mock(ScmItemSourceAccess.class);
        var proof = mock(RepositoryReadAccess.class);
        var commits = mock(GitCommitAuthors.class);
        var diffs = new GitReviewedDiff(git, authors, commits, proof, links);
        var item = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 7L);
        var work = new ProviderReference.Origin("7", "GITHUB", "GitHub", null).tool("repo", false);
        var base = "b".repeat(40);
        var head = "c".repeat(40);
        when(git.isEnabled()).thenReturn(true);
        assertThat(diffs.current(item, 8, work, 5, base, head)).isNull();
        when(proof.proof(1, 7, 5, 8, Set.of(Feature.CHANGES, Feature.FILES)))
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(Instant.MAX, "7")));
        when(authors.partlyWithheld(List.of(item), SourceReadAudience.PROCESSING))
                .thenReturn(Set.of(item))
                .thenReturn(Set.of());
        assertThat(diffs.current(item, 8, work, 5, base, head)).isNull();
        when(authors.partlyErased(List.of(item))).thenReturn(Set.of(item)).thenReturn(Set.of());
        assertThat(diffs.current(item, 8, work, 5, base, head)).isNull();
        verify(git, times(3)).isEnabled();
        verifyNoMoreInteractions(git);

        var key = new RepositoryKey(1, 5);
        var current =
                new ReviewedDiff.Current(null, List.of(new ReviewedDiff.CommitLine(head, "Title", Instant.EPOCH)), 1);
        when(git.<ReviewedDiff.Current>read(eq(key), any())).thenReturn(current);
        assertThat(diffs.current(item, 8, work, 5, base, head)).isNull();
        when(commits.readable(key, List.of(head))).thenReturn(true);
        assertThat(diffs.current(item, 8, work, 5, base, head)).isEqualTo(current);
    }

    private static EvidenceReader.Citation citation(String file, String quote, int line) {
        return new EvidenceReader.Citation(
                PullRequestContentSource.DIFF,
                "a",
                null,
                CitationSide.NEW,
                line,
                line,
                quote,
                CanonicalDigest.sha256Hex(file));
    }

    @Test
    void shouldNumberBothSidesAndLinkOnlyTheReviewedRevision() {
        var lines = GitReviewedDiff.lines("@@ -7,2 +8,2 @@\n same\n-before\n+after\n", "file", CitationSide.NEW);
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0).oldLine()).isEqualTo(7);
        assertThat(lines.get(1).newLine()).isNull();
        assertThat(lines.get(1).url()).isNull();
        assertThat(lines.get(2).oldLine()).isNull();
        assertThat(lines.get(2).url()).isEqualTo("file#L9");
        assertThat(GitReviewedDiff.lines("@@ -7,2 +8,2 @@\n same\n", null, CitationSide.OLD))
                .isEmpty();
    }

    @Test
    void shouldRequireTheComparisonBaseForRemovedLines() {
        var old = new ReviewedDiff.Location("a", CitationSide.OLD, 2, 2, null, null, "original");
        assertThat(old.matches("original", "head")).isTrue();
        assertThat(old.matches("other", "head")).isFalse();
        assertThat(old.matches("other", "original")).isFalse();
        assertThat(new ReviewedDiff.Location("a", CitationSide.OLD, 2, 2, null, null, null).matches("original", "head"))
                .isFalse();
    }

    @Test
    void shouldReturnOnlyMatchingHunkWhenTwoHunksChange() throws IOException {
        var location = new ReviewedDiff.Location("a", CitationSide.NEW, 2, 2, null, null, null);
        var citation = citation(AFTER, "new", 2);
        assertThat(GitReviewedDiff.hunk(BEFORE.getBytes(UTF_8), AFTER.getBytes(UTF_8), citation, location))
                .contains("@@", "-old", "+new")
                .doesNotContain("tail", "last");
        assertThat(GitReviewedDiff.hunk(BEFORE.getBytes(UTF_8), (AFTER + "later").getBytes(UTF_8), citation, location))
                .isNull();
        assertThat(GitReviewedDiff.hunk(null, AFTER.getBytes(UTF_8), citation, location))
                .isNull();
    }

    @Test
    void shouldRefuseWhenAmbiguousOffLineOrTooLong() throws IOException {
        assertThat(citation("aaa", "aa", 1).matches("aaa")).isFalse();
        assertThat(citation(AFTER, "new", 1).matches(AFTER)).isFalse();
        assertThat(citation(AFTER, "gap", 4).matches(AFTER)).isTrue();
        String big = "a\n".repeat(100);
        assertThat(GitReviewedDiff.hunk(
                        new byte[0],
                        big.getBytes(UTF_8),
                        citation(big, "a", 1),
                        new ReviewedDiff.Location("a", CitationSide.NEW, 1, 1, null, null, null)))
                .isNull();
    }
}
