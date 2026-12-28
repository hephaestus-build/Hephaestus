package de.tum.cit.aet.hephaestus.reviews.answers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.reviews.chat.ChatCitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.scm.domain.item.ScmCitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.CoverageOmission;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.OmissionReason;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.submission.adapter.TeamCitationVerifier;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.CitationCapabilities;
import de.tum.cit.aet.hephaestus.work.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalog;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContract;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.FolderSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.TeamVersionElements;
import jakarta.validation.Validator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ReviewAnswersTest extends BaseUnitTest {
    private static final SourceKind DOC = new SourceKind("docs.document.core");
    private static final SourceKind DIFF = new SourceKind("scm.pull-request.diff");
    private static final SourceKind TREE = new SourceKind("scm.repository.tree");
    private static final SourceKind THREAD = new SourceKind("chat.thread.core");
    private static final SourceKind REVIEW_THREADS = new SourceKind("scm.pull-request.reviews");
    private static final SourceKind BOARD = new SourceKind("design.work.snapshot");
    private static final String HEAD = "b".repeat(40);
    private static final String BASE = "a".repeat(40);

    @TempDir
    Path folder;

    private final JsonMapper json = new JsonMapper();
    private final ReviewEvidence files = mock(ReviewEvidence.class);
    private final ClasspathSourceCatalogRegistry catalogs = mock(ClasspathSourceCatalogRegistry.class);
    private final List<CitableText> texts = new ArrayList<>();
    private final List<FolderSource> paths = new ArrayList<>();

    @Test
    void shouldRequireTheLineForRepeatedQuotesAndCorrectTheLineForAUniqueQuote() throws IOException {
        var assignment = document(DOC);
        register(
                DOC,
                "context/document.txt",
                "context/document.txt",
                "Open the draft.\nOpen the draft.\nFinal answer.\n");
        var answers = captured(assignment.item().kind(), List.of());

        var ambiguous = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding("context/document.txt", null, "Open the draft.", null, null),
                whole(assignment));
        assertThat(ambiguous.refused()).contains("Give the line or a longer unique quote");
        var selected = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding("context/document.txt", 2, "Open  the draft.", null, null),
                whole(assignment));
        assertThat(citation(selected).startLine()).isEqualTo(2);
        var corrected = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding("context/document.txt", 45, "Final answer.", null, null),
                whole(assignment));
        assertThat(citation(corrected).startLine()).isEqualTo(3);
    }

    @Test
    void shouldMatchFoldedTextAndKeepTheCapturedCoordinates() throws IOException {
        var assignment = document(DOC);
        register(DOC, "doc.txt", "doc.txt", "Heading\n“That works” — Jane&apos;s check.\n");
        var answers = captured(assignment.item().kind(), List.of());
        var result = finding("doc.txt", 1, "+2| \"That works\" - Jane's check.", null, null);

        var place = citation(answers.assess(files, assignment, ReviewKind.ITEM, result, whole(assignment)));

        assertThat(place.startLine()).isEqualTo(2);
        assertThat(place.quote()).isEqualTo("“That works” — Jane&apos;s check.");
    }

    @Test
    void shouldRejectAnUnassignedSourceAndWordsLeftOutForAnotherPerson() throws IOException {
        var undeclared = new SourceKind("docs.document.comments");
        var assignment = document(DOC);
        register(DOC, "context/document.txt", "context/document.txt", "Visible.\n" + LeftOutWords.MARKER);
        register(undeclared, "context/comments.txt", "context/comments.txt", "Comment from another source.");
        var answers = captured(assignment.item().kind(), List.of(LeftOutWords.LIMITATION));
        var answer = new Answer.Result(
                ResultOutcome.NOT_MET,
                "The draft has a problem.",
                null,
                List.of(
                        problem("context/document.txt", null, LeftOutWords.MARKER, null, null),
                        problem("context/comments.txt", null, "Comment from another source.", null, null)),
                null,
                null);

        assertThat(answers.assess(files, assignment, ReviewKind.ITEM, answer, whole(assignment))
                        .refused())
                .contains("Quote words that are available", "captured source declared by this practice");
    }

    @Test
    void shouldRequireAnAddedOrExplicitlyRemovedLineForAChangedFileProblem() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 9L, null, null);
        var assignment = assignment(item, ScmVersion.pullRequest(BASE, HEAD, "Improve logs", ""), null, DIFF);
        String diff = """
                diff --git a/log.txt b/log.txt
                --- a/log.txt
                +++ b/log.txt
                @@ -1,2 +1,2 @@
                 existing
                -remove this
                +add that
                """;
        var change = json.createObjectNode()
                .put("base_sha", BASE)
                .put("head_sha", HEAD)
                .put("diff", diff);
        register(DIFF, "context/change.json", "context/change.json", json.writeValueAsString(change));
        register(DIFF, "log.txt", "context/citable/new/log.txt", "existing\nadd that\n", CitationSide.NEW, HEAD);
        register(DIFF, "log.txt", "context/citable/old/log.txt", "existing\nremove this\n", CitationSide.OLD, BASE);
        var answers = captured(item.kind(), List.of(), new ScmCitationVerifier(json));

        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding("log.txt", null, "existing", null, null),
                                whole(assignment))
                        .refused())
                .contains("If the change did not cause it");
        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding("log.txt", null, "add that", null, null),
                                whole(assignment))
                        .refused())
                .isNull();
        assertThat(citation(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding("log.txt", null, "remove this", true, null),
                                whole(assignment)))
                        .side())
                .isEqualTo(CitationSide.OLD);
    }

    @Test
    void shouldAdmitTheHeadingOfAChangedFileWithoutTextLines() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 9L, null, null);
        var assignment = assignment(item, ScmVersion.pullRequest(BASE, HEAD, "Rename images", ""), null, DIFF);
        String heading = "diff --git a/old.png b/new.png";
        String diff = heading + "\nsimilarity index 100%\nrename from old.png\nrename to new.png\n";
        var change = json.createObjectNode()
                .put("base_sha", BASE)
                .put("head_sha", HEAD)
                .put("diff", diff);
        register(DIFF, "context/change.json", "context/change.json", json.writeValueAsString(change));
        String patch = "context/change.json#/diff";
        register(DIFF, patch, "context/citable-records/diff.txt", diff);
        var answers = captured(item.kind(), List.of(), new ScmCitationVerifier(json));

        var verdict = answers.assess(
                files, assignment, ReviewKind.ITEM, finding(patch, 1, heading, null, null), whole(assignment));

        assertThat(verdict.refused()).isNull();
        assertThat(citation(verdict).quote()).isEqualTo(heading);
    }

    @Test
    void shouldRequireTwoQuotesWhenOneCrossesBoardElements() throws IOException {
        var version = UUID.randomUUID();
        var item = new ItemRef(1, 2, new ItemKind("design.board"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion(version.toString(), null), null, BOARD);
        var versions = mock(TeamVersionElements.class);
        var snapshot = new TeamVersionElements.SnapshotRef("work", "board");
        when(versions.kinds()).thenReturn(Set.of(item.kind()));
        when(versions.supports(item)).thenReturn(true);
        when(versions.snapshot(BOARD.value(), "board.txt")).thenReturn(Optional.of(snapshot));
        when(versions.elements(1, 9, item.kind(), version))
                .thenReturn(List.of(
                        new TeamVersionElements.ElementSpan(snapshot, "a", "note", "First note", 1, 1),
                        new TeamVersionElements.ElementSpan(snapshot, "b", "note", "Second note", 2, 2)));
        register(BOARD, "board.txt", "board.txt", "Ask about the date.\nAsk about the place.\n");
        var answers = captured(item.kind(), List.of(), new TeamCitationVerifier(versions));

        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding("board.txt", null, "Ask about the date.\nAsk about the place.", null, null),
                                whole(assignment))
                        .refused())
                .isEqualTo("Give two quotes.");
    }

    @Test
    void shouldRejectAProblemAboutWordsWrittenByAnotherConversationParticipant() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("chat.thread"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("thread:1", null), 31L, THREAD);
        String path = "context/conversation_thread.json";
        register(THREAD, path, path, """
                {
                  "messages" : [
                    {"accountId": "31", "text": "My words"},
                    {"accountId": "42", "text": "Another person's words"}
                  ]
                }
                """);
        register(THREAD, path + "#/messages/0/text", "context/citable-records/thread/zero.txt", "My words");
        register(
                THREAD, path + "#/messages/1/text", "context/citable-records/thread/one.txt", "Another person's words");
        var answers = captured(item.kind(), List.of());

        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding(path + "#/messages/1/text", null, "Another person's words", null, null),
                                whole(assignment))
                        .refused())
                .contains("participant under review");
        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding(path + "#/messages/0/text", null, "My words", null, null),
                                whole(assignment))
                        .refused())
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bo", "Ada"})
    void shouldRequireTheReviewedParticipantsQuoteFirstEvenWithTheSameDisplayName(String otherName) throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("chat.thread"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("thread:1", null), 31L, THREAD);
        String path = "context/conversation_thread.json";
        register(THREAD, path, path, """
                {"messages":[{"accountId":"31","author":"Ada","text":"Which version did you test?"},
                             {"accountId":"42","author":"%s","text":"Maybe the latest one."}]}
                """.formatted(otherName));
        var answers = captured(item.kind(), List.of());
        var other = new Answer.Evidence(path, 2, "Maybe the latest one.", null);
        var own = new Answer.Evidence(path, 1, "Which version did you test?", null);

        for (var ordered : List.of(List.of(other, own), List.of(own, other))) {
            var result = new Answer.Result(
                    ResultOutcome.MET, "The participant asks for a version.", ordered, null, null, null);
            var verdict = answers.assess(files, assignment, ReviewKind.ITEM, result, whole(assignment));
            if (ordered.getFirst().equals(own)) assertThat(verdict.refused()).isNull();
            else assertThat(verdict.refused()).contains("participant under review first");
        }
    }

    @Test
    void shouldRefuseAConversationQuoteEvenIfItsCitationVerifierIsAbsent() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("chat.thread"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("thread:1", null), 31L, THREAD);
        String path = "context/conversation_thread.json";
        register(THREAD, path, path, """
                {"messages":[{"accountId":"31","author":"Ada","text":"Which version did you test?"},
                             {"accountId":"42","author":"Bo","text":"Maybe the latest one."}]}
                """);
        var answers = captured(item.kind(), List.of(), false);
        var result = new Answer.Result(
                ResultOutcome.MET,
                "The participant answered.",
                List.of(new Answer.Evidence(path, 2, "Maybe the latest one.", null)),
                null,
                null,
                null);

        assertThat(answers.assess(files, assignment, ReviewKind.ITEM, result, whole(assignment))
                        .refused())
                .contains("person under review first");
    }

    @Test
    void shouldRequireTheExactOccurrenceOfWordsTwoParticipantsWrote() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("chat.thread"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("thread:1", null), 31L, THREAD);
        String path = "context/conversation_thread.json";
        register(THREAD, path, path, """
                {"messages":[{"accountId":"31","author":"Ada","text":"Maybe the latest one."},
                             {"accountId":"42","author":"Bo","text":"Maybe the latest one."}]}
                """);
        var answers = captured(item.kind(), List.of());

        var unspecified = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding(path, null, "Maybe the latest one.", null, null),
                whole(assignment));
        assertThat(unspecified.refused()).contains("1 (Ada)", "2 (Bo)");

        var own = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding(path, 1, "Maybe the latest one.", null, null),
                whole(assignment));
        var other = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding(path, 2, "Maybe the latest one.", null, null),
                whole(assignment));

        assertThat(own.refused()).isNull();
        assertThat(other.refused()).contains("participant under review first");
    }

    @Test
    void shouldLocateTheAuthorOfAQuoteWhenTwoTurnsAreOnTheSameJsonLine() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("chat.thread"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("thread:1", null), 31L, THREAD);
        String path = "context/conversation_thread.json";
        register(
                THREAD,
                path,
                path,
                "{\"messages\":[{\"accountId\":\"31\",\"text\":\"My own words\"},"
                        + "{\"accountId\":\"42\",\"text\":\"Their own words\"}]}");
        var answers = captured(item.kind(), List.of());

        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding(path, 1, "Their own words", null, null),
                                whole(assignment))
                        .refused())
                .contains("participant under review");
        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding(path, 1, "My own words", null, null),
                                whole(assignment))
                        .refused())
                .isNull();
    }

    @Test
    void shouldKeepAnAnswerWhenAllCapturedTextWasReadAndCaptureReportedAnOmission() throws IOException {
        var assignment = document(DOC);
        register(DOC, "doc.txt", "doc.txt", "Run the command.\n" + LeftOutWords.MARKER);
        var answers = captured(assignment.item().kind(), List.of(LeftOutWords.LIMITATION));
        var answer = new Answer.Result(
                ResultOutcome.MET,
                "The captured steps are present.",
                List.of(new Answer.Evidence("doc.txt", null, "Run the command.", null)),
                null,
                null,
                null);

        var measured = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                answer,
                Map.of(DOC.value(), new Answer.SourceRead(Answer.Read.WHOLE, null, null, null)));
        assertThat(measured.refused()).isNull();
        assertThat(Objects.requireNonNull(measured.candidate()).coverage())
                .isInstanceOfSatisfying(HostCoverage.class, proof -> {
                    assertThat(proof.complete()).isFalse();
                    assertThat(proof.omitted()).hasSize(1);
                });
    }

    @Test
    void shouldRejectAProblemAboutAReviewWrittenByAnotherReviewer() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request_review"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("review:1", null), 31L, REVIEW_THREADS);
        String path = "context/review_threads.json";
        register(REVIEW_THREADS, path, path, """
                {
                  "reviewRecipient": {"authorId": 201},
                  "reviewDecisions": [
                    {"authorId": 201, "body": "My review"},
                    {"authorId": 202, "body": "Another review"}
                  ]
                }
                """);
        var answers = captured(item.kind(), List.of());

        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding(path, null, "Another review", null, null),
                                whole(assignment))
                        .refused())
                .contains("reviewer under review");
        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding(path, null, "My review", null, null),
                                whole(assignment))
                        .refused())
                .isNull();
    }

    @Test
    void shouldRequireAWholeReadToAdmitMetAndMissing() throws IOException {
        var assignment = assignment(
                new ItemRef(1, 2, new ItemKind("docs.document"), 9L, null, null),
                new ItemVersion("docs:1", null),
                null,
                DOC,
                ReadNeed.COMPLETE);
        register(DOC, "doc.txt", "doc.txt", "Run the command.\n");
        var answers = captured(assignment.item().kind(), List.of());
        var read = Map.of(DOC.value(), new Answer.SourceRead(Answer.Read.PART, null, null, null));
        var met = new Answer.Result(
                ResultOutcome.MET,
                "The steps are present.",
                List.of(new Answer.Evidence("doc.txt", null, "Run the command.", null)),
                null,
                null,
                null);

        assertThat(answers.assess(files, assignment, ReviewKind.ITEM, met, read).refused())
                .contains("did not read all of docs.document.core");
        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding("doc.txt", null, "Run the command.", null, "the expected output"),
                                read)
                        .refused())
                .contains("did not read all of docs.document.core");
        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.ITEM,
                                finding("doc.txt", null, "Run the command.", null, null),
                                read)
                        .notRead())
                .as("A finding after an unsuccessful read cannot claim that a test was missing in its wording.")
                .isTrue();
        var measured = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                met,
                Map.of(DOC.value(), new Answer.SourceRead(Answer.Read.WHOLE, null, null, null)));
        assertThat(Objects.requireNonNull(measured.candidate()).coverage())
                .isInstanceOfSatisfying(HostCoverage.class, proof -> {
                    assertThat(proof.complete()).isTrue();
                    assertThat(proof.receipts()).hasSize(1);
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldWithholdAnAbsenceClaimWhenTheWorkflowLeftOutFileSixty(boolean mentionsMissing) throws IOException {
        var assignment = assignment(
                new ItemRef(1, 2, new ItemKind("docs.document"), 9L, null, null),
                new ItemVersion("docs:1", null),
                null,
                DOC,
                ReadNeed.COMPLETE);
        register(DOC, "doc.txt", "doc.txt", "Run the command.\n");
        var answers = captured(assignment.item().kind(), List.of());
        var problem = new Answer.Problem(
                "You shipped this without tests",
                "The reviewer needs a check.",
                Severity.MINOR,
                List.of(new Answer.Evidence("doc.txt", 1, "Run the command.", null)),
                mentionsMissing ? "a test" : null);
        var result = new Answer.Result(
                ResultOutcome.NOT_MET, "The review found no test.", null, List.of(problem), null, null);
        var read = Map.of(DOC.value(), new Answer.SourceRead(Answer.Read.WHOLE, "59 of 60 files", null, null));

        var verdict = answers.assess(files, assignment, ReviewKind.ITEM, result, read);

        assertThat(verdict.notRead()).isTrue();
        assertThat(verdict.candidate()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = ResultOutcome.class,
            names = {"MET", "NOT_MET", "COULD_NOT_DETERMINE"})
    void shouldWithholdAnAnswerAfterAnAgentFailedOnARequiredPart(ResultOutcome outcome) throws IOException {
        var assignment = document(DOC);
        register(DOC, "doc.txt", "doc.txt", "Run the command.\n");
        var answers = captured(assignment.item().kind(), List.of());
        var quote = new Answer.Evidence("doc.txt", 1, "Run the command.", null);
        var result = switch (outcome) {
            case MET -> new Answer.Result(outcome, "The command is given.", List.of(quote), null, null, null);
            case NOT_MET -> finding("doc.txt", 1, "Run the command.", null, null);
            case COULD_NOT_DETERMINE ->
                new Answer.Result(
                        outcome,
                        "The command may be ambiguous.",
                        List.of(quote),
                        null,
                        null,
                        List.of(new Answer.Open("Which command?", "Name the command.")));
            case DOES_NOT_APPLY -> throw new IllegalArgumentException("Choose a measured outcome");
        };
        var read = Map.of(DOC.value(), new Answer.SourceRead(Answer.Read.PART, null, null, null));

        var verdict = answers.assess(files, assignment, ReviewKind.ITEM, result, read);

        assertThat(verdict.notRead()).isTrue();
        assertThat(verdict.candidate()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = ReadNeed.class,
            names = {"REQUIRED", "COMPLETE"})
    void shouldRetainAWholeReadOfTheSelectedFilesWhenThePracticeAllowsIt(ReadNeed need) throws IOException {
        var assignment = assignment(
                new ItemRef(1, 2, new ItemKind("docs.document"), 9L, null, null),
                new ItemVersion("docs:1", null),
                null,
                DOC,
                need);
        register(DOC, "doc.txt", "doc.txt", "Run the command.\n");
        var answers = captured(assignment.item().kind(), List.of());
        var read = Map.of(DOC.value(), new Answer.SourceRead(Answer.Read.WHOLE, "59 of 60 files", null, null));

        var verdict = answers.assess(
                files, assignment, ReviewKind.ITEM, finding("doc.txt", 1, "Run the command.", null, null), read);

        if (need == ReadNeed.COMPLETE) {
            assertThat(verdict.notRead()).isTrue();
            assertThat(verdict.candidate()).isNull();
        } else {
            assertThat(verdict.refused()).isNull();
            assertThat(Objects.requireNonNull(verdict.candidate()).coverage())
                    .isInstanceOfSatisfying(HostCoverage.class, proof -> {
                        assertThat(proof.complete()).isFalse();
                        assertThat(proof.receipts()).isEmpty();
                        assertThat(proof.omitted())
                                .extracting(CoverageOmission::reason)
                                .containsExactly(OmissionReason.SELECTION);
                        assertThat(Objects.requireNonNull(Objects.requireNonNull(proof.sourcesRead())
                                                .get(DOC.value()))
                                        .path("leftOut")
                                        .asString())
                                .isEqualTo("59 of 60 files");
                    });
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldDecideApplicabilityFromAFileListOnlyIfTheCaptureDidNotCutIt(boolean cut) throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 9L, null, null);
        var assignment = assignment(item, ScmVersion.pullRequest(BASE, HEAD, "Update docs", ""), null, DIFF);
        register(DIFF, "change.txt", "change.txt", "Only the docs changed.\n");
        var answers = captured(item.kind(), cut ? List.of("FILES_LIMIT") : List.of());
        var result = new Answer.Result(ResultOutcome.DOES_NOT_APPLY, "Only the docs changed.", null, null, null, null);
        var read = Map.of(DIFF.value(), new Answer.SourceRead(Answer.Read.LISTED, null, null, null));

        var verdict = answers.assess(files, assignment, ReviewKind.ITEM, result, read);

        if (cut) {
            assertThat(verdict.notRead()).isTrue();
            assertThat(verdict.candidate()).isNull();
        } else {
            assertThat(verdict.refused()).isNull();
            assertThat(Objects.requireNonNull(verdict.candidate()).coverage())
                    .isInstanceOfSatisfying(HostCoverage.class, proof -> {
                        assertThat(proof.complete()).isFalse();
                        assertThat(proof.receipts()).isEmpty();
                        assertThat(proof.omitted())
                                .extracting(CoverageOmission::reason)
                                .containsExactly(OmissionReason.SELECTION);
                    });
        }
    }

    @Test
    void shouldWithholdMetWhenOnlyTheRequiredChangeFileListWasRead() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 9L, null, null);
        var assignment = assignment(item, ScmVersion.pullRequest(BASE, HEAD, "Update docs", ""), null, DIFF);
        register(DIFF, "change.txt", "change.txt", "Run the command.\n");
        var answers = captured(item.kind(), List.of());
        var result = new Answer.Result(
                ResultOutcome.MET,
                "The command is given.",
                List.of(new Answer.Evidence("change.txt", 1, "Run the command.", null)),
                null,
                null,
                null);
        var read = Map.of(DIFF.value(), new Answer.SourceRead(Answer.Read.LISTED, null, null, null));

        var verdict = answers.assess(files, assignment, ReviewKind.ITEM, result, read);

        assertThat(verdict.notRead()).isTrue();
        assertThat(verdict.candidate()).isNull();
    }

    @Test
    void shouldRejectTheListedStateForSourcesOtherThanTheChange() throws IOException {
        var assignment = document(DOC);
        register(DOC, "doc.txt", "doc.txt", "Run the command.\n");
        var answers = captured(assignment.item().kind(), List.of());
        var result = new Answer.Result(ResultOutcome.DOES_NOT_APPLY, "There is no code.", null, null, null, null);
        var read = Map.of(DOC.value(), new Answer.SourceRead(Answer.Read.LISTED, null, null, null));

        assertThat(answers.assess(files, assignment, ReviewKind.ITEM, result, read)
                        .refused())
                .contains("file list only for the change");
    }

    @ParameterizedTest
    @EnumSource(
            value = SourceExtent.class,
            names = {"PART_OF_PAGE", "WHOLE_PAGE"})
    void shouldOnlyAdmitAnExplicitAbsenceOnTheWholePage(SourceExtent extent) throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("design.board"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("board:1", null), null, BOARD, ReadNeed.COMPLETE);
        register(BOARD, "board.txt", "board.txt", "Which date works?\n");
        var answers = captured(assignment.item().kind(), List.of(), extent, true);

        var withAbsence = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding("board.txt", 1, "Which date works?", null, "an answer"),
                whole(assignment));
        var observation = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding("board.txt", 1, "Which date works?", null, null),
                whole(assignment));

        assertThat(observation.refused()).isNull();
        if (extent == SourceExtent.PART_OF_PAGE) {
            assertThat(withAbsence.refused()).contains("Only a part of this was captured");
            assertThat(withAbsence.notRead()).isFalse();
        } else assertThat(withAbsence.refused()).isNull();
    }

    @Test
    void shouldRefuseAnAbsenceWhenTheCaptureCutTheListOfChangedFiles() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 9L, null, null);
        var assignment = assignment(item, ScmVersion.pullRequest(BASE, HEAD, "Update checks", ""), null, DIFF);
        String diff = """
                diff --git a/log.txt b/log.txt
                --- a/log.txt
                +++ b/log.txt
                @@ -1 +1 @@
                -old
                +new
                """;
        var change = json.createObjectNode()
                .put("base_sha", BASE)
                .put("head_sha", HEAD)
                .put("diff", diff);
        register(DIFF, "context/change.json", "context/change.json", json.writeValueAsString(change));
        register(DIFF, "log.txt", "context/citable/new/log.txt", "new\n", CitationSide.NEW, HEAD);
        var answers = captured(item.kind(), List.of("FILES_LIMIT"), new ScmCitationVerifier(json));

        var verdict = answers.assess(
                files, assignment, ReviewKind.ITEM, finding("log.txt", 1, "new", null, "a test"), whole(assignment));

        assertThat(verdict.refused()).contains("Only a part of this was captured");
        assertThat(verdict.notRead()).isFalse();
    }

    @Test
    void shouldAdmitAnAbsenceInALinkedIssueThatWasCapturedWhole() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 9L, null, null);
        var linked = LinkedWorkItemContentSource.KIND;
        var assignment = assignment(item, ScmVersion.pullRequest(BASE, HEAD, "Update checks", ""), null, linked);
        register(linked, "issue.txt", "issue.txt", "Add a check for failures.\n");
        var answers = captured(
                item.kind(), List.of(LinkedWorkItemContentSource.NOT_PROVEN_COMPLETE), new ScmCitationVerifier(json));

        var verdict = answers.assess(
                files,
                assignment,
                ReviewKind.ITEM,
                finding("issue.txt", 1, "Add a check for failures.", null, "an example"),
                whole(assignment));

        assertThat(verdict.refused()).isNull();
    }

    @Test
    void shouldRequireAQuoteFromTheFileTheScanReviews() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.file"), null, 9L, "run.txt");
        var assignment = assignment(item, new ItemVersion("file:1", HEAD), null, TREE);
        register(TREE, "helper.txt", "repos/reviewed/helper.txt", "Launch the helper.\n", CitationSide.NEW, HEAD);
        var answers = captured(item.kind(), List.of());

        assertThat(answers.assess(
                                files,
                                assignment,
                                ReviewKind.SCAN,
                                finding("helper.txt", null, "Launch the helper.", null, null),
                                whole(assignment))
                        .refused())
                .contains("Quote the file this scan reviews");
    }

    private static Answer.Result finding(
            String path, @Nullable Integer line, String quote, @Nullable Boolean removed, @Nullable String missing) {
        return new Answer.Result(
                ResultOutcome.NOT_MET,
                "A repair is due.",
                null,
                List.of(problem(path, line, quote, removed, missing)),
                null,
                null);
    }

    private static Map<String, Answer.SourceRead> whole(ReviewAssignmentSnapshot assignment) {
        return assignment.practice().definition().reads(assignment.practice().level()).sources().stream()
                .collect(Collectors.toMap(
                        source -> source.source().value(),
                        source -> new Answer.SourceRead(Answer.Read.WHOLE, null, null, null)));
    }

    private static Answer.Problem problem(
            String path, @Nullable Integer line, String quote, @Nullable Boolean removed, @Nullable String missing) {
        return new Answer.Problem(
                "A step is unclear",
                "A reader needs to know what to do.",
                Severity.MINOR,
                List.of(new Answer.Evidence(path, line, quote, removed)),
                missing);
    }

    private static EvidenceCitation citation(ReviewAnswers.Verdict verdict) {
        assertThat(verdict.refused()).isNull();
        return Objects.requireNonNull(verdict.candidate())
                .problems()
                .getFirst()
                .citations()
                .getFirst();
    }

    private static ReviewAssignmentSnapshot document(SourceKind source) {
        return assignment(
                new ItemRef(1, 2, new ItemKind("docs.document"), 9L, null, null),
                new ItemVersion("docs:1", null),
                null,
                source);
    }

    private static ReviewAssignmentSnapshot assignment(
            ItemRef item, ItemVersion version, @Nullable Long person, SourceKind source) {
        return assignment(item, version, person, source, ReadNeed.REQUIRED);
    }

    private static ReviewAssignmentSnapshot assignment(
            ItemRef item, ItemVersion version, @Nullable Long person, SourceKind source, ReadNeed need) {
        var level = item.path() == null ? PracticeLevel.ITEM : PracticeLevel.MEMBER;
        var definition = mock(PracticeDefinition.class);
        when(definition.reads(level))
                .thenReturn(new PracticeReads("3.2.0", List.of(new PracticeReadSource(source, need))));
        var practice = mock(PinnedPractice.class);
        when(practice.definition()).thenReturn(definition);
        when(practice.level()).thenReturn(level);
        lenient().when(practice.practiceVersionId()).thenReturn(32L);
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(UUID.randomUUID(), 31, 2),
                item,
                version,
                person == null ? List.of() : List.of(person),
                "clear-names",
                practice);
    }

    private void register(SourceKind source, String path, String staged, String body) throws IOException {
        register(source, path, staged, body, CitationSide.NEW, null);
    }

    private void register(
            SourceKind source, String path, String staged, String body, CitationSide side, @Nullable String commit)
            throws IOException {
        String digest = CanonicalDigest.sha256Hex(body);
        var target = folder.resolve(staged);
        Files.createDirectories(target.getParent());
        Files.writeString(target, body);
        paths.add(new FolderSource(
                source,
                new CapturedSource(staged, "text/plain", digest, body.getBytes(StandardCharsets.UTF_8).length)));
        texts.add(new CitableText(source.value(), path, side, commit, staged, digest));
        lenient().when(files.readText(staged, digest)).thenReturn(Optional.of(body));
    }

    private ReviewAnswers captured(ItemKind kind, List<String> limitations, CitationVerifier... verifiers) {
        return captured(kind, limitations, true, verifiers);
    }

    private ReviewAnswers captured(
            ItemKind kind, List<String> limitations, boolean installVerifier, CitationVerifier... verifiers) {
        return captured(kind, limitations, null, installVerifier, verifiers);
    }

    private ReviewAnswers captured(
            ItemKind kind,
            List<String> limitations,
            @Nullable SourceExtent extent,
            boolean installVerifier,
            CitationVerifier... verifiers) {

        var catalog = mock(SourceCatalog.class);
        when(catalogs.current()).thenReturn(catalog);
        var sources = paths.stream()
                .map(FolderSource::kind)
                .distinct()
                .map(source -> {
                    var contract = mock(SourceContract.class);
                    var capability = new CitationCapabilities(
                            source.equals(DIFF) ? CitationRequirement.OPTIONAL : CitationRequirement.FORBIDDEN,
                            source.equals(DIFF) || source.equals(TREE)
                                    ? CitationRequirement.OPTIONAL
                                    : CitationRequirement.FORBIDDEN);
                    lenient().when(catalog.source(source)).thenReturn(Optional.of(contract));
                    lenient().when(contract.appliesTo(kind.value())).thenReturn(true);
                    lenient().when(contract.citation()).thenReturn(capability);
                    lenient().when(catalogs.requireSource(source)).thenReturn(contract);
                    lenient()
                            .when(catalogs.isSourceUsePermitted(source, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                            .thenReturn(true);
                    return new SourceCapture(
                            source,
                            new SourceCaptureState.Available(
                                    SourceContentState.NON_EMPTY,
                                    limitations.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL,
                                    new SourceCaptureFacts(Instant.EPOCH, null, null, null),
                                    limitations,
                                    extent),
                            EvidenceSnapshotFixtures.citation(source),
                            paths.stream()
                                    .filter(path -> path.kind().equals(source))
                                    .map(FolderSource::file)
                                    .toList());
                })
                .toList();
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.2.0"),
                "a".repeat(64),
                kind.value(),
                Instant.EPOCH,
                sources,
                List.of(),
                paths,
                texts);
        when(files.capture()).thenReturn(json.createObjectNode().set("manifest", json.valueToTree(manifest)));
        lenient().when(files.workspaceId()).thenReturn(1L);
        lenient().when(files.verificationDirectory()).thenReturn(new EvidenceDirectory("inputs/", folder));
        var installed = new ArrayList<>(List.of(verifiers));
        if (installVerifier && installed.isEmpty()) {
            var chat = new ChatCitationVerifier(json);
            if (chat.kinds().contains(kind)) installed.add(chat);
            else {
                var adapter = new ScmCitationVerifier(json);
                if (adapter.kinds().contains(kind)) {
                    var scm = spy(adapter);
                    lenient()
                            .doReturn(new CitationVerdict(List.of(), Map.of()))
                            .when(scm)
                            .verify(any());
                    installed.add(scm);
                }
            }
        }
        return new ReviewAnswers(
                installed,
                catalogs,
                json,
                mock(ResultAdmissionService.class),
                mock(ReviewJobAssignments.class),
                mock(EvidenceFileReads.class),
                mock(Validator.class),
                new ItemDescriptorRegistry(List.of(new ThreadItemDescriptor(), new PullRequestReviewItemDescriptor())));
    }
}
