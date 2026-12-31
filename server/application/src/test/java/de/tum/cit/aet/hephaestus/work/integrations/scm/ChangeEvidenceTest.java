package de.tum.cit.aet.hephaestus.work.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLabelFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.work.spi.ToolChangeEvidence;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ChangeEvidenceTest {
    private static final String HEAD = "a".repeat(40);
    private final ToolChangeEvidence store = mock();
    private final RepositoryReadAccess access = mock();
    private final ScmItemSourceAccess authors = mock();
    private final ScmReferences references = mock();
    private final ScmReferences.Page page = mock();
    private final IdentityProviderLookup providers = mock();
    private final ReviewedDiff diffs = mock();
    private final PullRequestContentSource comments = mock();
    private final ScmCaptureConsent consent = mock();
    private final StoredWorkReader stored = mock();
    private final JsonMapper json = new JsonMapper();
    private final ChangeEvidence evidence = new ChangeEvidence(
            List.of(store),
            access,
            authors,
            references,
            providers,
            diffs,
            comments,
            consent,
            json,
            new ScmLinks(ScmLabelFixtures.manifests()),
            stored);
    private final ItemRef item = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 3L, 4L, 7L, "GITHUB");
    private final EvidenceReader.Request header =
            new EvidenceReader.Request(item, 8, "earlier", null, Map.of(), null, false);
    private final ProviderReference.Origin origin = new ProviderReference.Origin("7", "GITHUB", "Tool", null);
    private final ProviderReference.Visible place = origin.tool("repo", false);
    private final ProviderReference.Visible source = new ProviderReference.Visible(
            "AVAILABLE",
            "3",
            item.kind().value(),
            origin,
            new ProviderReference.Noun("change", "changes"),
            "#2",
            "Title",
            null,
            "https://source.example.org/test/repo/pull/2",
            null,
            null,
            null,
            place.asPlace());

    @BeforeEach
    void authorize() {
        when(access.proof(eq(1L), eq(7L), eq(5L), eq(8L), any()))
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(Instant.MAX, "7")));
        when(page.onConnection(7L)).thenReturn(page);
        when(references.page(1)).thenReturn(page);
        when(page.repository(6, 5, "repo", null)).thenReturn(place);
        when(page.work(6, 3, item.kind(), 2, "Title", null, false, place)).thenReturn(source);
        when(page.work(6, 3, item.kind(), 2, null, null, false, place)).thenReturn(source);
    }

    private void work(String notes, String checksFor) {
        work(notes, checksFor, "GITHUB");
    }

    private void work(String notes, String checksFor, String tool) {
        var run = new HeadCheckRuns.Run(
                "Build", "CI", "failed", true, "https://ci.example.org/job?key=value", null, null);
        var checks = json.writeValueAsString(new HeadCheckRuns(checksFor, List.of(run), true, Instant.EPOCH, null));
        var row = new ToolChangeEvidence.Work(
                3,
                6,
                5,
                "repo",
                null,
                null,
                2,
                "Title",
                false,
                "main",
                "topic",
                HEAD,
                Instant.EPOCH,
                checks,
                null,
                null,
                null,
                true,
                notes,
                Instant.EPOCH);
        when(store.work(eq(1L), eq(7L), eq(2L), eq(tool), anyBoolean())).thenReturn(Optional.of(row));
        when(stored.discussion(3))
                .thenReturn(Optional.of(
                        notes.equals("NONE") ? StoredDiscussion.WHOLE : new StoredDiscussion("INTERNAL_NOTES", false)));
    }

    @Test
    void shouldRejectMissingRepositoryProofAndAmbiguousPlace() {
        work("NONE", HEAD);
        when(access.proof(eq(1L), eq(7L), eq(5L), eq(8L), any())).thenReturn(Optional.empty());
        assertThat(evidence.read(header)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(access.proof(1L, 7L, 5L, 8L, Set.of(Feature.CHANGES, Feature.FILES)))
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(Instant.MAX, "7")));
        when(page.repository(6, 5, "repo", null)).thenReturn(ProviderReference.UNAVAILABLE);
        assertThat(evidence.read(header)).isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(comments, diffs);
    }

    @Test
    void shouldNotBorrowProofFromAnotherImport() {
        work("NONE", HEAD);
        when(access.proof(eq(1L), eq(7L), eq(5L), eq(8L), any())).thenReturn(Optional.empty());
        when(access.proof(eq(1L), eq(9L), eq(5L), eq(8L), any()))
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(Instant.MAX, "9")));
        when(access.confirmedForAll(eq(1L), eq(List.of(5L)), any())).thenReturn(Set.of(5L));
        assertThat(evidence.read(header)).isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(references, comments, diffs);
    }

    @Test
    void shouldKeepTheTitleButHideCodeWithoutFileAccess() {
        work("NONE", HEAD);
        when(access.proof(1L, 7L, 5L, 8L, Set.of(Feature.CHANGES, Feature.FILES)))
                .thenReturn(Optional.empty());
        assertThat(evidence.read(header)).isInstanceOfSatisfying(EvidencePiece.Header.class, h -> {
            assertThat(h.source()).isEqualTo(source);
            assertThat(h.version()).isNull();
            assertThat(h.base()).isNull();
            assertThat(h.head()).isNull();
            assertThat(h.checks()).isEmpty();
        });
    }

    @Test
    void shouldKeepOnlyChecksForTheStoredHead() {
        work("NONE", HEAD);
        assertThat(evidence.read(header)).isInstanceOfSatisfying(EvidencePiece.Header.class, h -> {
            assertThat(h.version()).isEqualTo(HEAD);
            assertThat(h.checks()).singleElement().isInstanceOfSatisfying(ProviderReference.Visible.class, check -> {
                assertThat(Objects.requireNonNull(check.state()).name()).isEqualTo("failed");
                assertThat(check.url()).isNull();
            });
        });
        work("NONE", "b".repeat(40));
        assertThat(evidence.read(header))
                .isInstanceOfSatisfying(
                        EvidencePiece.Header.class, h -> assertThat(h.checks()).isEmpty());
    }

    @Test
    void shouldShowOnlyACheckWhoseCapturedRecordAndOccurrenceStillMatch() {
        work("NONE", HEAD);
        var runs = new HeadCheckRuns(
                HEAD,
                List.of(new HeadCheckRuns.Run("Build", "CI", "failed", true, "https://ci.example.org/job", null, null)),
                true,
                Instant.EPOCH,
                null);
        var pull = new PullRequest();
        pull.setHeadRefOid(HEAD);
        pull.observeHeadCheckRuns(runs);
        var checks = PullRequestChecksRecord.current(pull, HEAD);
        var kind = PullRequestContentSource.CHECKS;
        var state = new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                SourceCompleteness.COMPLETE,
                new SourceCaptureFacts(Instant.EPOCH, null, null, null));
        String digest = Objects.requireNonNull(SourceFingerprint.of(
                json, kind, state, Map.of(PullRequestContentSource.CHECKS_FILE, json.writeValueAsBytes(checks))));
        var location = new EvidenceReader.Citation(
                kind,
                "context/checks.json#/head_check_runs/runs/0/name",
                null,
                CitationSide.NEW,
                1,
                1,
                "Build",
                CanonicalDigest.sha256Hex("Build"));
        var version =
                ScmVersion.pullRequest("b".repeat(40), HEAD, "Title", null).value();
        var request =
                new EvidenceReader.Request(item, 8, version, Instant.EPOCH, Map.of(kind, digest), location, false);
        assertThat(evidence.read(request))
                .isInstanceOfSatisfying(
                        EvidencePiece.Header.class,
                        h -> assertThat(h.checks())
                                .singleElement()
                                .isInstanceOfSatisfying(
                                        ProviderReference.Visible.class,
                                        c -> assertThat(c.title()).isEqualTo("Build")));
        assertThat(evidence.read(new EvidenceReader.Request(
                        item, 8, version, Instant.EPOCH, Map.of(kind, "different"), location, false)))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        when(access.proof(1L, 7L, 5L, 8L, Set.of(Feature.CHANGES, Feature.FILES)))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(Instant.MAX, "7")));
        assertThat(evidence.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        work("NONE", "b".repeat(40));
        assertThat(evidence.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldRequireEveryContributorBeforeReadingTheFiles() {
        work("NONE", HEAD);
        var citation = new EvidenceReader.Citation(
                PullRequestContentSource.DIFF,
                "a",
                HEAD,
                CitationSide.NEW,
                1,
                1,
                "line",
                CanonicalDigest.sha256Hex("line"));
        var request = new EvidenceReader.Request(item, 8, "reviewed", null, Map.of(), citation, false);
        when(authors.partlyWithheld(List.of(item), SourceReadAudience.PROCESSING))
                .thenReturn(Set.of(item))
                .thenReturn(Set.of());
        assertThat(evidence.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(authors.partlyErased(List.of(item))).thenReturn(Set.of(item));
        assertThat(evidence.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(diffs);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRequireTheWholePermittedRecordForEitherDiscussion(IdentityProviderType type) {
        var provider = new IdentityProviderLookup.Provider(6, type, "https://source.example.org");
        when(providers.findById(6)).thenReturn(Optional.of(provider));
        var kind = Objects.requireNonNull(IntegrationKind.of(type));
        var item = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 3L, 4L, 7L, kind.name());
        var origin = new ProviderReference.Origin("7", kind.name(), kind.name(), null);
        var place = origin.tool("repo", false);
        var source = new ProviderReference.Visible(
                "AVAILABLE",
                "3",
                item.kind().value(),
                origin,
                this.source.noun(),
                "#2",
                "Title",
                null,
                "https://source.example.org/test/repo/"
                        + (kind.equals(IntegrationKind.GITHUB) ? "pull/2" : "-/merge_requests/2"),
                null,
                null,
                null,
                place.asPlace());
        var anchor = kind.equals(IntegrationKind.GITHUB) ? "#discussion_r" : "#note_";
        when(page.repository(6, 5, "repo", null)).thenReturn(place);
        when(page.work(6, 3, item.kind(), 2, null, null, false, place)).thenReturn(source);
        var rows = json.createArrayNode();
        var row = rows.addObject()
                .put("id", 9)
                .put("thread", 12)
                .put("author", "writer")
                .put("author_id", 42)
                .put("body", "Reply");
        rows.addObject()
                .put("id", 10)
                .put("thread", 12)
                .put("in_reply_to", 9)
                .put("author", "writer")
                .put("author_id", 42)
                .put("body", "Another reply");
        var state = new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                SourceCompleteness.COMPLETE,
                new SourceCaptureFacts(Instant.EPOCH, null, null, null));
        var fingerprint = Objects.requireNonNull(SourceFingerprint.of(
                json,
                PullRequestContentSource.COMMENTS,
                state,
                Map.of("context/comments.json", json.writeValueAsBytes(rows))));
        var citation = new EvidenceReader.Citation(
                PullRequestContentSource.COMMENTS,
                "context/comments.json#/0/body",
                null,
                null,
                1,
                1,
                "Reply",
                CanonicalDigest.sha256Hex("Reply"));
        var request = new EvidenceReader.Request(
                item, 8, "reviewed", null, Map.of(PullRequestContentSource.COMMENTS, fingerprint), citation, true);
        work("INTERNAL", HEAD, kind.name());
        assertThat(evidence.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(comments);
        work("NONE", HEAD, kind.name());
        when(store.boundedComments(1, 7, 3)).thenReturn(true);
        when(store.thread(1, 7, 3, 12))
                .thenReturn(List.of(
                        new ToolChangeEvidence.ThreadState(
                                10, "RESOLVED", Instant.EPOCH, null, null, source.url() + anchor + "17"),
                        new ToolChangeEvidence.ThreadState(
                                9, "RESOLVED", Instant.EPOCH, null, null, source.url() + anchor + "16")));
        User writer = mock();
        when(writer.getId()).thenReturn(45L);
        when(writer.getNativeId()).thenReturn(42L);
        when(comments.commentsForRead(eq(3L), any())).thenAnswer(call -> {
            Predicate<User> refused = call.getArgument(1);
            return refused.test(writer) ? json.createArrayNode() : rows;
        });
        assertThat(evidence.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(consent.mayRead(writer, provider)).thenReturn(true);
        assertThat(evidence.read(request)).isInstanceOfSatisfying(EvidencePiece.ReviewThread.class, t -> {
            assertThat(t.turns()).extracting(EvidencePiece.Turn::text).containsExactly("Reply", "Another reply");
            assertThat(t.turns())
                    .extracting(turn -> ((ProviderReference.Visible) turn.message()).url())
                    .containsExactly(source.url() + anchor + "16", source.url() + anchor + "17");
            assertThat(t.resolved()).isTrue();
        });
        String suggestion = "```suggestion\nreturn 2;\n```";
        row.put("body", suggestion)
                .put("commit_id", HEAD)
                .put("line", 5)
                .put("side", "RIGHT")
                .put("path", "a");
        String pinned = Objects.requireNonNull(SourceFingerprint.of(
                json,
                PullRequestContentSource.COMMENTS,
                state,
                Map.of("context/comments.json", json.writeValueAsBytes(rows))));
        var inline = new EvidenceReader.Citation(
                PullRequestContentSource.COMMENTS,
                citation.path(),
                null,
                null,
                2,
                2,
                "return 2;",
                CanonicalDigest.sha256Hex(suggestion));
        var onLine = new EvidenceReader.Request(
                item,
                8,
                ScmVersion.pullRequest("b".repeat(40), HEAD, "Title", null).value(),
                null,
                Map.of(PullRequestContentSource.COMMENTS, pinned),
                inline,
                false);
        when(diffs.open(any(), eq(source), any(), any(), any())).thenAnswer(call -> {
            ReviewedDiff.Location location = call.getArgument(4);
            return new EvidencePiece.Diff(
                    "DIFF",
                    source,
                    onLine.version(),
                    null,
                    List.of(),
                    location.path(),
                    "@@ -5 +5 @@",
                    location.side(),
                    location.first(),
                    location.last(),
                    location.comment(),
                    location.suggestion(),
                    List.of(),
                    null,
                    null);
        });
        assertThat(evidence.read(onLine)).isInstanceOfSatisfying(EvidencePiece.Diff.class, d -> {
            assertThat(d.suggestion()).isEqualTo("return 2;");
            assertThat(d.startLine()).isEqualTo(5);
            assertThat(Objects.requireNonNull(d.thread()).path()).isEqualTo("a");
            assertThat(Objects.requireNonNull(d.thread()).line()).isEqualTo(5);
            assertThat(Objects.requireNonNull(d.comment()).text()).isEqualTo(suggestion);
        });
        var file = new EvidenceReader.Citation(
                PullRequestContentSource.DIFF,
                "a",
                HEAD,
                CitationSide.NEW,
                5,
                5,
                "return 2;",
                CanonicalDigest.sha256Hex("file"));
        var location = new EvidenceReader.Request(item, 8, onLine.version(), null, onLine.fingerprints(), file, false);
        assertThat(evidence.read(location))
                .isInstanceOfSatisfying(
                        EvidencePiece.Diff.class,
                        d -> assertThat(Objects.requireNonNull(d.thread()).line())
                                .isEqualTo(5));
        row.put("body", "Later edit");
        assertThat(evidence.read(location))
                .isInstanceOfSatisfying(
                        EvidencePiece.Diff.class, d -> assertThat(d.thread()).isNull());
        assertThat(evidence.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
    }
}
