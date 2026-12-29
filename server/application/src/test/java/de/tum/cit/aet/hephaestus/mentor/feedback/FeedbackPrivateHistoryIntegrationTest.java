package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class FeedbackPrivateHistoryIntegrationTest extends BaseIntegrationTest {
    @MockitoSpyBean
    ProductItemQuery productItems;

    private static final Path FABRIC_ROOT = temporaryDirectory();
    private static final String ADMISSION_DIGEST = "a".repeat(64);
    private static final String ITEM_VERSION = "history-work-v1";
    private final Set<Long> unavailableItems = new HashSet<>();

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PracticeModelTestFixtures fixtures;

    @Autowired
    private ReviewAdmissionData admissionData;

    @Autowired
    private ResultStore resultStore;

    @Autowired
    private ResultRepository results;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelResolver resolver;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private JobEvidenceFiles files;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    // The native provider is outside this proof; authorization, history selection and copy custody stay real.
    @MockitoBean
    private ScmItemSourceAccess sourceAccess;

    @MockitoBean(name = "scmItemService", enforceOverride = true)
    private ScmItemService source;

    @MockitoSpyBean
    private FeedbackHistoryQueryService historyQuery;

    private ReviewIntegrationData.Scenario scenario;
    private IdentityProvider provider;

    @DynamicPropertySource
    static void evidenceStore(DynamicPropertyRegistry registry) {
        registry.add("hephaestus.fabric.root", FABRIC_ROOT::toString);
    }

    @AfterAll
    static void removeEvidenceStore() throws IOException {
        FileUtils.deleteDirectory(FABRIC_ROOT.toFile());
    }

    @BeforeEach
    void setUpHistory() {
        databaseTestUtils.cleanDatabase();
        unavailableItems.clear();
        when(sourceAccess.kinds()).thenReturn(Set.of(new ItemKind("scm.pull_request")));
        when(sourceAccess.permits(any(), any()))
                .thenAnswer(call ->
                        !unavailableItems.contains(call.<ItemRef>getArgument(0).itemId()));
        when(source.supports(any()))
                .thenAnswer(call -> call.<ItemRef>getArgument(0).kind().equals(new ItemKind("scm.pull_request")));
        when(source.pin(any(), isNull()))
                .thenAnswer(call -> ItemFixtures.snapshot(call.getArgument(0), Map.of())
                        .version(new ItemVersion(ITEM_VERSION, null))
                        .build());
        doReturn(new ProductItemQuery.FingerprintRead(
                        Map.of(new SourceKind("scm.pull-request.core"), "a".repeat(64)), null))
                .when(productItems)
                .read(any(), any(), any(), isNull());
        scenario = data.scenario();
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE workspace_id=? AND id=?",
                scenario.workspace().getId(),
                scenario.practice().getId());
        // A note waits only for a person whom Hephaestus can answer.
        jdbc.update(
                "UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?",
                scenario.account().getId());
        AdmittedReviewJobFixtures.snapshot(scenario.workspace(), connections, models, bindings, resolver, mapper);
        AdmittedReviewJobFixtures.conversationBinding(scenario.workspace(), connections, models, bindings);
        provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://private-history.example"));
    }

    @Test
    void shouldRetainShownConversationFeedbackWhenTheRealResultWriterReplacesItsClaim() {
        Result original;
        try (var captured = admittedResult(scenario, Instant.now().minusSeconds(600), "501")) {
            original = captured.result();
        }
        var shown = fixtures.feedback(
                original,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Notes prepared by an earlier release.");
        postedConversation(shown, "The words actually delivered in conversation.");
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            assertThat(captured.result().getId()).isNotEqualTo(original.getId());
            assertThat(captured.result().getEndedAt()).isNull();
            var old = results.findByIdAndWorkspaceId(original.getId(), original.getWorkspaceId())
                    .orElseThrow();
            assertThat(old.getEndReason()).isEqualTo(ResultEndReason.REPLACED);
            assertThat(historyQuery.find(original.getWorkspaceId(), shown.getId(), shown.getDeveloperId()))
                    .hasValueSatisfying(entry -> {
                        assertThat(entry.body()).isEqualTo("The words actually delivered in conversation.");
                        assertThat(entry.resultIds()).containsExactly(original.getId());
                    });
        }
    }

    private CapturedResult admittedResult(ReviewIntegrationData.Scenario about, Instant orderedAt, String subject) {
        var pending = admissionData.pending(about, orderedAt, about.account().getId(), ITEM_VERSION);
        var job = ownedPending(pending);
        var inputs = capture(job, subject);
        try {
            var result = admitResult(pending);
            jdbc.update(
                    "UPDATE review_job SET admission_attempt=0,admission_digest=? WHERE workspace_id=? AND id=?",
                    ADMISSION_DIGEST,
                    job.getWorkspaceId(),
                    job.getId());
            return new CapturedResult(result, jobs.findById(job.getId()).orElseThrow(), inputs);
        } catch (RuntimeException | Error failure) {
            inputs.close();
            throw failure;
        }
    }

    /** The pending job runs under the lease its run holds. */
    private ReviewJob ownedPending(ReviewAdmissionData.Pending pending) {
        return jobs.findById(pending.jobId()).orElseThrow();
    }

    private Result admitResult(ReviewAdmissionData.Pending pending) {
        var receipt = resultStore.admit(
                pending.review().getWorkspaceId(),
                pending.review().getId(),
                pending.jobId(),
                0,
                List.of(admissionData.candidate(pending, ResultOutcome.NOT_MET)));
        assertThat(receipt.withheldItems()).isEmpty();
        assertThat(receipt.resultIds()).hasSize(1);
        return results.findByIdAndWorkspaceId(
                        receipt.resultIds().getFirst(), pending.review().getWorkspaceId())
                .orElseThrow();
    }

    /** The developer's one conversation, which holds every answer that showed them feedback. */
    private UUID mainConversation(Feedback feedback) {
        var existing = jdbc.queryForList(
                "SELECT id FROM conversation WHERE workspace_id=? AND account_id=?",
                UUID.class,
                feedback.getWorkspaceId(),
                feedback.getDeveloperId());
        if (!existing.isEmpty()) return existing.getFirst();
        var created = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)"
                        + " VALUES (?,?,?,now(),now())",
                created,
                feedback.getWorkspaceId(),
                feedback.getDeveloperId());
        return created;
    }

    /** A completed Hephaestus answer that showed {@code words} through {@code show_feedback}, and its posted copy. */
    private void postedConversation(Feedback feedback, String words) {
        var conversation = mainConversation(feedback);
        int seq = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT COALESCE(max(seq),0)+1 FROM conversation_entry WHERE workspace_id=? AND conversation_id=?",
                Integer.class,
                feedback.getWorkspaceId(),
                conversation));
        var turn = UUID.randomUUID();
        var answer = UUID.randomUUID();
        var callId = "call-" + feedback.getId();
        UUID run = UUID.randomUUID();
        jdbc.update(ConversationTurnRunRows.insert(run, feedback.getWorkspaceId(), conversation, "DONE", 1));
        jdbc.update(
                "INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,"
                        + "attempt,run_id,created_at,finished_at) VALUES (?,?,?,?,?,'DONE','APP',1,?,now(),now())",
                turn,
                feedback.getWorkspaceId(),
                conversation,
                feedback.getDeveloperId(),
                turn.toString(),
                run);
        var call = Map.of(
                "type",
                "toolCall",
                "id",
                callId,
                "name",
                "show_feedback",
                "arguments",
                Map.of("feedbackId", feedback.getId().toString(), "text", words));
        jdbc.update(
                "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,turn_id,kind,surface,"
                        + "text,payload,created_at) VALUES (?,?,?,?,?,?,'ANSWER','APP','',?::jsonb,now())",
                answer,
                feedback.getWorkspaceId(),
                conversation,
                feedback.getDeveloperId(),
                seq,
                turn,
                mapper.writeValueAsString(Map.of("message", Map.of("role", "assistant", "content", List.of(call)))));
        jdbc.update(
                "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,turn_id,kind,surface,"
                        + "text,payload,created_at) VALUES (?,?,?,?,?,?,'TOOL_RESULT','APP','',?::jsonb,now())",
                UUID.randomUUID(),
                feedback.getWorkspaceId(),
                conversation,
                feedback.getDeveloperId(),
                seq + 1,
                turn,
                mapper.writeValueAsString(Map.of(
                        "message",
                        Map.of(
                                "role",
                                "toolResult",
                                "toolCallId",
                                callId,
                                "toolName",
                                "show_feedback",
                                "isError",
                                false))));
        var id = FeedbackIds.copy(feedback.getId(), FeedbackCopyKind.CHAT_TURN, 0);
        var at = Objects.requireNonNull(feedback.getDeliveredAt());
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(id)
                .workspaceId(feedback.getWorkspaceId())
                .feedbackId(feedback.getId())
                .kind(FeedbackCopyKind.CHAT_TURN)
                .position(0)
                .state(FeedbackCopyState.POSTED)
                .writeKey(id.toString())
                .writeStartedAt(at)
                .postedAt(at)
                .conversationTurnId(turn)
                .conversationEntryId(answer)
                .createdAt(at)
                .build());
    }

    private PreparedJobInputs capture(ReviewJob job, String subject) {
        files.beginPersonCapture(job);
        recorder.recordIdentity(new PersonCopyIdentity("GITLAB", provider.getServerUrl(), subject, null));
        return files.prepare(
                job,
                new PreparedEvidence(
                        Map.of(
                                "context/history-fixture.txt",
                                "Retained evidence for the history-custody test.".getBytes(StandardCharsets.UTF_8)),
                        null),
                null);
    }

    private JsonNode receipt(ReviewJob job) {
        return mapper.readTree(Objects.requireNonNull(jdbc.queryForObject(
                "SELECT payload::text FROM person_evidence_copy WHERE workspace_id=? AND job_id=?",
                String.class,
                job.getWorkspaceId(),
                job.getId())));
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("private-feedback-history-");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private record CapturedResult(Result result, ReviewJob job, PreparedJobInputs inputs) implements AutoCloseable {
        @Override
        public void close() {
            inputs.close();
        }
    }
}
