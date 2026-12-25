package de.tum.cit.aet.hephaestus.accounts.auth.export;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountFeedbackExport;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PendingAnswerRedactions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * #5668: while another person's erasure is admitted and not complete, the account export leaves out each message that a
 * remaining step of that erasure will redact, as that step will leave it out. The steps and the export read those
 * messages from one home: each step's seed, followed by the redaction's own statement.
 *
 * <p>The erasure selects the workspace because a review there copied the erased developer's data, so its last step
 * redacts every answer after a tool result that can copy anyone's data. The teammate's feedback from that review is
 * frozen; the teammate's other feedback is not.
 */
class PendingAnswerRedactionExportIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String DERIVED = "Pin the base image by digest in the release workflow.";
    private static final String OWN = "Name each test after the behaviour it checks.";
    private static final String COPIED = "The repository file says the erased developer's name.";

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private EntityManager entities;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private AccountFeedbackExport feedbackExport;

    @Autowired
    private AccountConversationExport conversations;

    @Autowired
    private PendingAnswerRedactions pendingAnswers;

    @Autowired
    private ExportGenerationWorker worker;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicInteger seq = new AtomicInteger();
    private final Map<Long, Copied> evidenceCopies = new HashMap<>();
    private Workspace workspace;
    private long teammate;
    private long administrator;
    private PersonIdentity erased;
    private UUID derived;
    private UUID own;

    @BeforeEach
    void setUpTeammateFeedback() {
        var developer = persistUser("pending-answer-teammate");
        workspace = createWorkspace("pending-answer", "Hephaestus", "pending-answer-org", AccountType.ORG, developer);
        teammate = accountId(developer);
        administrator =
                Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
        erased = erasedDeveloper(5668L, 56_681L);
        var copying = modelFixtures.result(copyingWork(workspace, 56_681L), teammate, "Derived");
        var copied = Objects.requireNonNull(evidenceCopies.get(56_681L));
        // Admission records the people that a copying result's receipt names as the result's own copied identities.
        modelFixtures.copied(
                copying, new PersonCopyIdentity("GITLAB", copied.provider().getServerUrl(), copied.subject(), null));
        derived = delivered(copying, DERIVED);
        var unrelated = modelFixtures.work(workspace, "pending-answer-own", "scm.pull_request", 56_682L);
        own = delivered(modelFixtures.result(unrelated, teammate, "Own result"), OWN);
    }

    /**
     * Rows 1, 2 and 17: the answer that showed frozen feedback, and a later answer whose basis read it, stay out. A later
     * answer that read neither stays.
     */
    @Test
    void shouldLeaveOutABoundAnswerAndTheAnswerDerivedFromIt() {
        UUID conversation = conversation(teammate, workspace);
        UUID first = turn(conversation, teammate, workspace);
        message(conversation, first, "USER", "How do I pin my images?");
        UUID bound = showing(conversation, first, derived, DERIVED);
        postedReceipt(derived, first, bound);
        UUID second = turn(conversation, teammate, workspace);
        message(conversation, second, "USER", "And for the test images?");
        UUID reader = message(conversation, second, "ANSWER", "Do the same as for the release images.");
        readBy(reader, bound);
        UUID third = turn(conversation, teammate, workspace);
        message(conversation, third, "USER", "Thanks.");
        message(conversation, third, "ANSWER", "You are welcome.");

        failed(admit(erased));

        assertThat(texts(teammate))
                .containsExactly("How do I pin my images?", "And for the test images?", "Thanks.", "You are welcome.");
    }

    /**
     * Rows 3 and 4: a turn that claimed frozen feedback without a bound answer shows its words in any of its answers. The
     * feedback step redacts them all, so the export leaves them out: a planned claim, and a claim that a receipt settled
     * unconfirmed.
     */
    @Test
    void shouldLeaveOutTheAnswersOfAClaimedTurnWithoutABoundAnswer() {
        UUID conversation = conversation(teammate, workspace);
        UUID planned = turn(conversation, teammate, workspace);
        message(conversation, planned, "USER", "What did the review say?");
        message(conversation, planned, "ANSWER", "The review asked you to pin the image.");
        claim(derived, planned, false);
        UUID unconfirmed = turn(conversation, teammate, workspace);
        message(conversation, unconfirmed, "USER", "Say it again?");
        message(conversation, unconfirmed, "ANSWER", "Pin the image by digest.");
        claim(derived, unconfirmed, true);

        failed(admit(erased));

        assertThat(texts(teammate)).containsExactly("What did the review say?", "Say it again?");
    }

    /**
     * Rows 5, 7 and 15: in a workspace that the erasure selected, the answer and the digest after a copying tool result
     * stay out. The answer before it stays, and so does an answer after such a result in a workspace that the erasure did
     * not select.
     */
    @Test
    void shouldLeaveOutWhatFollowsACopyingToolResultInASelectedWorkspace() {
        copyingConversation(teammate, workspace);
        var elsewhere = createWorkspace(
                "pending-answer-elsewhere", "Elsewhere", "pending-answer-elsewhere", AccountType.ORG, persistUser("x"));
        UUID other = conversation(teammate, elsewhere);
        UUID otherTurn = turn(other, teammate, elsewhere);
        entry(elsewhere, other, teammate, otherTurn, "USER", "Read the other file.", null);
        entry(elsewhere, other, teammate, otherTurn, "TOOL_RESULT", "", readResult());
        entry(elsewhere, other, teammate, otherTurn, "ANSWER", "The other file is fine.", null);

        failed(admit(erased));

        // Two conversations created at the same time: the export orders them by id.
        assertThat(texts(teammate))
                .containsExactlyInAnyOrder(
                        "Hello.",
                        "Hello, how can I help?",
                        "Read the file.",
                        "Read the other file.",
                        "The other file is fine.");
    }

    /** Row 8: a preview freezes nothing, so every message stays. */
    @Test
    void shouldKeepEveryMessageWithoutAnActiveErasure() {
        copyingConversation(teammate, workspace);

        personData.preview(administrator, null, List.of(erased));

        assertThat(texts(teammate)).contains(COPIED, "A digest of the week.");
    }

    /** Row 9: a step that a pass no longer runs adds no seed. The feedback step's receipt stops its claimed answers. */
    @Test
    void shouldReadNoSeedOfAStepWithAReceipt() {
        UUID conversation = conversation(teammate, workspace);
        UUID planned = turn(conversation, teammate, workspace);
        message(conversation, planned, "USER", "What did the review say?");
        message(conversation, planned, "ANSWER", "The review asked you to pin the image.");
        claim(derived, planned, false);
        UUID request = admit(erased);
        failed(request);
        assertThat(texts(teammate)).containsExactly("What did the review say?");

        jdbc.update(
                "UPDATE person_data_request SET completed_json=CAST(? AS text) WHERE id=?",
                "{\"feedback_copy\":{\"count\":1,\"completedAt\":\"2026-01-01T00:00:00Z\",\"administratorAccountId\":null}}",
                request);

        assertThat(texts(teammate))
                .containsExactly("What did the review say?", "The review asked you to pin the image.");
    }

    /**
     * Row 14: a posted conversation piece of feedback that no erasure froze reads its words from its answer. When the last
     * step will redact that answer, the piece keeps its place and leaves out its words.
     */
    @Test
    void shouldLeaveOutTheWordsOfAPostedPieceWhoseAnswerIsPending() {
        UUID conversation = conversation(teammate, workspace);
        UUID turn = turn(conversation, teammate, workspace);
        message(conversation, turn, "USER", "Read the file, then show my feedback.");
        entry(workspace, conversation, teammate, turn, "TOOL_RESULT", "", readResult());
        UUID answer = showing(conversation, turn, own, OWN);
        postedReceipt(own, turn, answer);
        assertThat(chatPieceBody())
                .as("the piece reads its words from the answer")
                .isEqualTo(OWN);

        failed(admit(erased));

        assertThat(chatPieceBody()).isNull();
    }

    /** Row 16: each active request adds its own seed. */
    @Test
    void shouldLeaveOutTheSeedsOfEveryActiveRequest() {
        copyingConversation(teammate, workspace);
        var second = createWorkspace(
                "pending-answer-second", "Second", "pending-answer-second", AccountType.ORG, persistUser("y"));
        var secondErased = erasedDeveloper(5669L, 56_691L);
        copyingWork(second, 56_691L);
        UUID other = conversation(teammate, second);
        UUID otherTurn = turn(other, teammate, second);
        entry(second, other, teammate, otherTurn, "USER", "Read the second file.", null);
        entry(second, other, teammate, otherTurn, "TOOL_RESULT", "", readResult());
        entry(second, other, teammate, otherTurn, "ANSWER", "The second file names someone.", null);

        failed(admit(erased));
        failed(admit(secondErased));

        assertThat(texts(teammate))
                .containsExactlyInAnyOrder(
                        "Hello.", "Hello, how can I help?", "Read the file.", "Read the second file.");
    }

    /**
     * Row 12: a member of a selected workspace took an export before the admission. The admission expires it in its own
     * transaction, as a stopped erasure can wait without bound. A member of another workspace keeps theirs.
     */
    @Test
    void shouldExpireTheReadyExportOfAMemberOfASelectedWorkspaceAtAdmission() {
        var member = persistUser("pending-answer-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        long memberAccount = accountId(member);
        copyingConversation(memberAccount, workspace);
        var bystander = persistUser("pending-answer-bystander");
        var elsewhere = createWorkspace(
                "pending-answer-bystander", "Bystander", "pending-answer-bystander", AccountType.ORG, bystander);
        long bystanderAccount = accountId(bystander);
        copyingConversation(bystanderAccount, elsewhere);
        long ready = readyExport(memberAccount);
        long kept = readyExport(bystanderAccount);
        assertThat(payload(ready, memberAccount)).contains(COPIED);

        admit(erased);

        assertExpired(ready, memberAccount);
        assertThat(read(kept, bystanderAccount).getStatus()).isEqualTo(AccountExport.Status.READY);
        long fresh = readyExport(memberAccount);
        assertThat(payload(fresh, memberAccount)).contains("Hello.").doesNotContain(COPIED);
    }

    /**
     * Row 10: one home. Every message of the teammate that the resumed erasure then redacts was left out of the export
     * before it.
     */
    @Test
    void shouldLeaveOutEveryMessageThatTheErasureThenRedacts() {
        // One main conversation per account and workspace: the later turns continue it.
        UUID conversation = copyingConversation(teammate, workspace);
        UUID first = turn(conversation, teammate, workspace);
        message(conversation, first, "USER", "How do I pin my images?");
        UUID bound = showing(conversation, first, derived, DERIVED);
        postedReceipt(derived, first, bound);
        UUID second = turn(conversation, teammate, workspace);
        message(conversation, second, "USER", "And for the test images?");
        readBy(message(conversation, second, "ANSWER", "Do the same."), bound);
        UUID request = admit(personData, erased);
        failed(request);
        var messages = jdbc.query("""
                SELECT e.id FROM conversation_entry e JOIN conversation c ON c.id=e.conversation_id
                WHERE c.account_id=? AND e.kind IN ('USER','ANSWER','DIGEST') AND e.redacted_at IS NULL
                """, (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class)), teammate);
        var leftOut = Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(teammate);
            return pendingAnswers.pendingAmong(teammate, messages);
        }));

        personData.requestErasure(request, administrator, true, false);
        ErasureFixtures.run(personData, request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var redacted = jdbc.queryForList("""
                SELECT e.id FROM conversation_entry e JOIN conversation c ON c.id=e.conversation_id
                WHERE c.account_id=? AND e.kind IN ('USER','ANSWER','DIGEST') AND e.redacted_at IS NOT NULL
                """, UUID.class, teammate);
        assertThat(redacted).isNotEmpty();
        assertThat(leftOut).containsAll(redacted);
    }

    /**
     * A conversation in the workspace: a greeting before any tool result, then a question whose turn read a repository
     * file, the answer after it, and a later digest.
     */
    private UUID copyingConversation(long account, Workspace in) {
        UUID conversation = conversation(account, in);
        UUID greeting = turn(conversation, account, in);
        entry(in, conversation, account, greeting, "USER", "Hello.", null);
        entry(in, conversation, account, greeting, "ANSWER", "Hello, how can I help?", null);
        UUID read = turn(conversation, account, in);
        entry(in, conversation, account, read, "USER", "Read the file.", null);
        entry(in, conversation, account, read, "TOOL_RESULT", "", readResult());
        entry(in, conversation, account, read, "ANSWER", COPIED, null);
        entry(in, conversation, account, null, "DIGEST", "A digest of the week.", null);
        return conversation;
    }

    /** The erased developer; {@link #copyingWork} records a review whose evidence copied their data. */
    private PersonIdentity erasedDeveloper(long subject, long itemSource) {
        var provider = gitProviderRepository.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITLAB, "https://" + Unique.name("pending-answer") + ".example"));
        userRepository.saveAndFlush(TestUserFactory.createUser(subject, "erased-" + subject, provider));
        evidenceCopies.put(itemSource, new Copied(provider, Long.toString(subject)));
        return new PersonIdentity(Objects.requireNonNull(provider.getId()), Long.toString(subject), null);
    }

    private record Copied(IdentityProvider provider, String subject) {}

    private PracticeModelTestFixtures.Work copyingWork(Workspace in, long itemSource) {
        var copied = Objects.requireNonNull(evidenceCopies.get(itemSource));
        var work = modelFixtures.work(in, "pending-answer-" + itemSource, "scm.pull_request", itemSource);
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)"
                        + " VALUES (?,?,?,'ERASED',CAST(? AS jsonb))",
                UUID.randomUUID(),
                in.getId(),
                work.job().getId(),
                mapper.writeValueAsString(Map.of(
                        "identities",
                        List.of(new PersonCopyIdentity(
                                "GITLAB", copied.provider().getServerUrl(), copied.subject(), null)),
                        "repositories",
                        List.of())));
        return work;
    }

    /** Admits the erasure of the stores that say what they will redact among the exported answers. */
    private UUID admit(PersonIdentity identity) {
        return admit(
                TestErasure.of(beans)
                        .only(
                                "feedback_copy",
                                "feedback",
                                "conversation_entry_feedback_copy",
                                ConversationEntryRepository.COPIES_PERSON_DATA_STORE)
                        .build(),
                identity);
    }

    private UUID admit(PersonDataService erasure, PersonIdentity identity) {
        UUID request = erasure.preview(administrator, null, List.of(identity))
                .request()
                .getId();
        erasure.requestErasure(request, administrator, true, false);
        assertThat(erasure.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        return request;
    }

    private void failed(UUID request) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> Objects.requireNonNull(entities.find(PersonDataRequest.class, request))
                        .fail("TEST"));
    }

    /** The export's messages, read under the owner's scope as the export worker reads them. */
    private List<String> texts(long account) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(account);
            return conversations.messages(account).stream()
                    .map(AccountConversationExport.Message::text)
                    .toList();
        }));
    }

    private @Nullable String chatPieceBody() {
        var received = Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(teammate);
            return feedbackExport.received(teammate);
        }));
        return received.stream()
                .filter(row -> row.feedbackId().equals(own))
                .flatMap(row -> row.pieces().stream())
                .filter(piece -> piece.kind().equals("CHAT_TURN"))
                .findFirst()
                .orElseThrow()
                .body();
    }

    private UUID conversation(long account, Workspace in) {
        UUID conversation = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at) VALUES (?,?,?,?,?)",
                conversation,
                in.getId(),
                account,
                Timestamp.from(AT),
                Timestamp.from(AT));
        return conversation;
    }

    private UUID turn(UUID conversation, long account, Workspace in) {
        UUID turn = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        jdbc.update(ConversationTurnRunRows.insert(run, in.getId(), conversation, "DONE", 1));
        jdbc.update(
                "INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,"
                        + "attempt,run_id,created_at,finished_at) VALUES (?,?,?,?,?,'DONE','APP',1,?,?,?)",
                turn,
                in.getId(),
                conversation,
                account,
                "request-" + turn,
                run,
                Timestamp.from(AT),
                Timestamp.from(AT));
        return turn;
    }

    /** A message of the teammate's conversation in the main workspace. */
    private UUID message(UUID conversation, @Nullable UUID turn, String kind, String text) {
        return entry(workspace, conversation, teammate, turn, kind, text, null);
    }

    private UUID entry(
            Workspace in,
            UUID conversation,
            long account,
            @Nullable UUID turn,
            String kind,
            String text,
            @Nullable JsonNode payload) {
        UUID id = UUID.randomUUID();
        int at = seq.incrementAndGet();
        jdbc.update(
                "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,turn_id,seq,kind,surface,text,"
                        + "payload,created_at) VALUES (?,?,?,?,?,?,?,'APP',?,CAST(? AS jsonb),?)",
                id,
                in.getId(),
                conversation,
                account,
                turn,
                at,
                kind,
                text,
                payload == null ? null : mapper.writeValueAsString(payload),
                Timestamp.from(AT.plusSeconds(at)));
        return id;
    }

    private static JsonNode readResult() {
        return ConversationLedgerFixtures.toolResult(
                ConversationLedgerFixtures.piId(), "call-read", "read", COPIED, false);
    }

    /** An answer that showed the feedback through {@code show_feedback}, with the tool result that confirmed it. */
    private UUID showing(UUID conversation, UUID turn, UUID feedback, String words) {
        String call = "call-" + UUID.randomUUID();
        UUID answer = entry(
                workspace,
                conversation,
                teammate,
                turn,
                "ANSWER",
                words,
                ConversationLedgerFixtures.showFeedback(
                        ConversationLedgerFixtures.piId(), words, Map.of(call, feedback), words));
        entry(
                workspace,
                conversation,
                teammate,
                turn,
                "TOOL_RESULT",
                "",
                ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), call, "show_feedback", "Shown", false));
        return answer;
    }

    /** A later entry whose attempt's basis read {@code source}. */
    private void readBy(UUID reader, UUID source) {
        UUID basis = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO basis_edge (basis_id, source_id, source_kind, source_revision, workspace_id)"
                        + " VALUES (?, ?, 'ENTRY', 0, ?)",
                basis,
                source,
                workspace.getId());
        jdbc.update("UPDATE conversation_entry SET basis_id = ? WHERE id = ?", basis, reader);
    }

    private void postedReceipt(UUID feedback, UUID turn, UUID answer) {
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,state,conversation_turn_id,"
                        + "conversation_entry_id,created_at,posted_at) VALUES (?,?,?,'CHAT_TURN',?,NULL,'POSTED',?,?,?,?)",
                UUID.randomUUID(),
                workspace.getId(),
                feedback,
                seq.incrementAndGet(),
                turn,
                answer,
                Timestamp.from(AT),
                Timestamp.from(AT));
    }

    /** A claim of the turn without a bound answer: planned, or started and settled unconfirmed by a receipt. */
    private void claim(UUID feedback, UUID turn, boolean settledUnconfirmed) {
        UUID copy = UUID.randomUUID();
        if (settledUnconfirmed)
            jdbc.update(
                    "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_key,write_started_at,"
                            + "conversation_turn_id,stop_reason,readback,last_error,created_at) VALUES (?,?,?,'CHAT_TURN',?,"
                            + "'WRITE_STARTED',?,?,?,'DELIVERY_UNCONFIRMED','UNKNOWN','The turn stopped.',?)",
                    copy,
                    workspace.getId(),
                    feedback,
                    seq.incrementAndGet(),
                    copy.toString(),
                    Timestamp.from(AT),
                    turn,
                    Timestamp.from(AT));
        else
            jdbc.update(
                    "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,state,conversation_turn_id,"
                            + "created_at) VALUES (?,?,?,'CHAT_TURN',?,NULL,'PLANNED',?,?)",
                    copy,
                    workspace.getId(),
                    feedback,
                    seq.incrementAndGet(),
                    turn,
                    Timestamp.from(AT));
    }

    private UUID delivered(Result result, String body) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,"
                        + "created_at,delivered_at) VALUES (?,?,?,?,?,'ON_WORK','DELIVERED',?,?,?)",
                id,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getItemId(),
                teammate,
                body,
                Timestamp.from(AT),
                Timestamp.from(AT));
        jdbc.update(
                "INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                id,
                result.getId(),
                teammate);
        return id;
    }

    private long readyExport(long accountId) {
        long exportId = Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.save(new AccountExport(accountId)).getId();
        }));
        worker.generate(exportId, accountId);
        assertThat(read(exportId, accountId).getStatus()).isEqualTo(AccountExport.Status.READY);
        return exportId;
    }

    private AccountExport read(long exportId, long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.findById(exportId).orElseThrow();
        }));
    }

    private String payload(long exportId, long accountId) {
        return new String(Objects.requireNonNull(read(exportId, accountId).getPayload()), StandardCharsets.UTF_8);
    }

    private void assertExpired(long exportId, long accountId) {
        var export = read(exportId, accountId);
        assertThat(export.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(export.getPayload()).isNull();
    }
}
