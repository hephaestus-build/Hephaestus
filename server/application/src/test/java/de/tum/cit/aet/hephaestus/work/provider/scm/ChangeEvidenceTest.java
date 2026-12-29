package de.tum.cit.aet.hephaestus.work.provider.scm;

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
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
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
    private final ScmEvidenceStore store = mock();
    private final RepositoryReadAccess access = mock();
    private final ScmItemSourceAccess authors = mock();
    private final ScmReferences references = mock();
    private final ScmReferences.Page page = mock();
    private final IdentityProviderLookup providers = mock();
    private final ReviewedDiff diffs = mock();
    private final PullRequestContentSource comments = mock();
    private final ScmCaptureConsent consent = mock();
    private final JsonMapper json = new JsonMapper();
    private final ChangeEvidence evidence =
            new ChangeEvidence(store, access, authors, references, providers, diffs, comments, consent, json);
    private final ItemRef item = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 3L, 4L, null);
    private final EvidenceReader.Request header =
            new EvidenceReader.Request(item, 8, "earlier", null, Map.of(), null, false);
    private final ProviderReference.Origin origin = new ProviderReference.Origin("7", "tool", "Tool", null);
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
            null,
            null,
            null,
            null,
            place.asPlace());

    @BeforeEach
    void authorize() {
        when(access.confirmedForAll(eq(1L), eq(List.of(5L)), any())).thenReturn(Set.of(5L));
        when(references.page(1)).thenReturn(page);
        when(page.repository(6, 5, "repo")).thenReturn(place);
        when(page.work(6, 3, item.kind(), 2, "Title", null, false, place)).thenReturn(source);
        when(page.work(6, 3, item.kind(), 2, null, null, false, place)).thenReturn(source);
    }

    private void work(String notes, String checksFor) {
        var run = new HeadCheckRuns.Run(
                "Build", "CI", "failed", true, "https://ci.example.org/job?key=value", null, null);
        var checks = json.writeValueAsString(new HeadCheckRuns(checksFor, List.of(run), true, Instant.EPOCH, null));
        var row = new ScmEvidenceStore.Work(
                3,
                6,
                5,
                "repo",
                2,
                "Title",
                false,
                "main",
                "topic",
                HEAD,
                Instant.EPOCH,
                checks,
                true,
                notes,
                Instant.EPOCH);
        when(store.work(eq(1L), eq(2L), any(), any(), any(), anyBoolean())).thenReturn(Optional.of(row));
    }

    @Test
    void shouldRejectMissingRepositoryProofAndAmbiguousPlace() {
        work("NONE", HEAD);
        when(access.confirmedForAll(eq(1L), eq(List.of(5L)), any()))
                .thenReturn(Set.of())
                .thenReturn(Set.of(5L));
        assertThat(evidence.read(header)).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        when(page.repository(6, 5, "repo")).thenReturn(ProviderReference.UNAVAILABLE);
        assertThat(evidence.read(header)).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        verifyNoInteractions(comments, diffs);
    }

    @Test
    void shouldKeepOnlyChecksForTheStoredHead() {
        work("NONE", HEAD);
        assertThat(evidence.read(header)).isInstanceOfSatisfying(EvidencePieceDTO.Header.class, h -> {
            assertThat(h.version()).isEqualTo(HEAD);
            assertThat(h.checks()).singleElement().isInstanceOfSatisfying(ProviderReference.Visible.class, check -> {
                assertThat(Objects.requireNonNull(check.state()).name()).isEqualTo("failed");
                assertThat(check.url()).isNull();
            });
        });
        work("NONE", "b".repeat(40));
        assertThat(evidence.read(header))
                .isInstanceOfSatisfying(
                        EvidencePieceDTO.Header.class,
                        h -> assertThat(h.checks()).isEmpty());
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
        assertThat(evidence.read(request)).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        when(authors.partlyErased(List.of(item))).thenReturn(Set.of(item));
        assertThat(evidence.read(request)).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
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
        var rows = json.createArrayNode();
        var row = rows.addObject()
                .put("id", 9)
                .put("thread", 12)
                .put("author", "writer")
                .put("author_id", 42)
                .put("body", "Reply");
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
        work("INTERNAL", HEAD);
        assertThat(evidence.read(request)).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        verifyNoInteractions(comments);
        work("NONE", HEAD);
        when(store.boundedComments(1, 3, item.kind().value())).thenReturn(true);
        when(store.thread(1, 3, item.kind().value(), 12, 9))
                .thenReturn(Optional.of(new ScmEvidenceStore.ThreadState("RESOLVED", Instant.EPOCH, null, null)));
        User writer = mock();
        when(writer.getId()).thenReturn(45L);
        when(writer.getNativeId()).thenReturn(42L);
        when(comments.commentsForRead(eq(3L), eq(kind), any())).thenAnswer(call -> {
            Predicate<User> refused = call.getArgument(2);
            return refused.test(writer) ? json.createArrayNode() : rows;
        });
        assertThat(evidence.read(request)).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        when(consent.mayRead(writer, provider)).thenReturn(true);
        assertThat(evidence.read(request)).isInstanceOfSatisfying(EvidencePieceDTO.ReviewThread.class, t -> {
            assertThat(t.turns()).extracting(EvidencePieceDTO.Turn::text).containsExactly("Reply");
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
        when(diffs.open(any(), eq(source), eq(onLine), eq(inline), any())).thenAnswer(call -> {
            ReviewedDiff.Location location = call.getArgument(4);
            return new EvidencePieceDTO.Diff(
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
                    location.suggestion());
        });
        assertThat(evidence.read(onLine)).isInstanceOfSatisfying(EvidencePieceDTO.Diff.class, d -> {
            assertThat(d.suggestion()).isEqualTo("return 2;");
            assertThat(d.startLine()).isEqualTo(5);
            assertThat(Objects.requireNonNull(d.comment()).text()).isEqualTo(suggestion);
        });
        row.put("body", "Later edit");
        assertThat(evidence.read(request)).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
    }
}
