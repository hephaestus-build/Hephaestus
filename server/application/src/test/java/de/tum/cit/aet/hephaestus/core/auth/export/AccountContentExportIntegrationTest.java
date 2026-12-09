package de.tum.cit.aet.hephaestus.core.auth.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountFeedbackExport;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

class AccountContentExportIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String CARD_WORDS = "Name each test after the behaviour it checks.";

    @Autowired
    private ExportBundleAssembler assembler;

    @Autowired
    private AccountConversationExport conversations;

    @Autowired
    private AccountFeedbackExport feedbackExport;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackDecisionRepository decisions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcClient jdbc;

    private long seq;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldExportWhatTheAccountWroteAndTheFeedbackItReceivedButNotOtherPeoplesWords() {
        var scenario = data.scenario();
        long account = Objects.requireNonNull(scenario.account().getId());
        long workspace = scenario.workspace().getId();
        var other = data.member(workspace);
        UUID conversation = conversation(workspace, account);
        entry(conversation, "USER", "How do I split this pull request?", null);
        entry(conversation, "ANSWER", "Split it by the two features.", null);
        entry(conversation, "TOOL_RESULT", "A tool read someone else's work.", null);
        entry(conversation, "USER", "A message that was redacted.", AT);
        entry(
                conversation(workspace, Objects.requireNonNull(other.getId())),
                "USER",
                "Another member's message.",
                null);

        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        UUID delivered = feedback(result, account, "DELIVERED", "Name the tests after the behaviour.", AT);
        copy(delivered, workspace, 0, "POSTED", "Posted on the work.");
        copy(delivered, workspace, 1, "PLANNED", "Never posted.");
        // Hephaestus shows feedback in a conversation as a card: the words are in its show_feedback call, and the
        // answer's text barely mentions them. The export reads them from that call, not from the chat receipt.
        Card card = cardAnswer(conversation, delivered, "Here is one thing to change.", CARD_WORDS);
        chatTurn(delivered, workspace, 2, card);
        UUID withdrawn = feedback(result, account, "DELIVERED", "Withdrawn words.", AT.plusSeconds(1));
        copy(withdrawn, workspace, 0, "POSTED", "Withdrawn piece.");
        decisions.saveAndFlush(FeedbackDecision.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace)
                .feedbackId(withdrawn)
                .actorAccountId(account)
                .action(FeedbackDecisionAction.WITHDRAW)
                .reason("The wording was wrong.")
                .decidedAt(AT.plusSeconds(60))
                .build());
        feedback(result, account, "READY", "Not delivered yet.", null);
        feedback(result, account, "REPLACED", "Replaced words.", AT.plusSeconds(2));
        feedback(result, other.getId(), "DELIVERED", "Feedback for another member.", AT.plusSeconds(3));
        response(delivered, workspace, "DISAGREE", "The tests already say it.");

        ExportBundle bundle = assembler
                .assemble(account)
                .withErasableSources(
                        conversations.messages(account),
                        List.of(),
                        new ExportBundle.ErasableFeedback(
                                feedbackExport.received(account),
                                feedbackExport.responses(account),
                                feedbackExport.flags(account)),
                        null,
                        List.of());

        assertThat(bundle.conversationMessages())
                .extracting(AccountConversationExport.Message::author, AccountConversationExport.Message::text)
                .containsExactly(
                        tuple("USER", "How do I split this pull request?"),
                        tuple("ANSWER", "Split it by the two features."),
                        tuple("ANSWER", "Here is one thing to change."));
        assertThat(bundle.conversationMessages().getFirst().workspace())
                .isEqualTo(scenario.workspace().getWorkspaceSlug());
        assertThat(bundle.feedbackReceived())
                .extracting(AccountFeedbackExport.Received::feedbackId)
                .containsExactly(delivered, withdrawn);
        assertThat(bundle.feedbackReceived().getFirst()).satisfies(received -> {
            assertThat(received.body()).isEqualTo("Name the tests after the behaviour.");
            assertThat(received.pieces())
                    .extracting(AccountFeedbackExport.Piece::body)
                    .containsExactly("Posted on the work.", CARD_WORDS);
            assertThat(received.withdrawnAt()).isNull();
        });
        assertThat(bundle.feedbackReceived().getLast()).satisfies(received -> {
            assertThat(received.body()).isNull();
            assertThat(received.pieces()).isEmpty();
            assertThat(received.withdrawnAt()).isEqualTo(AT.plusSeconds(60));
        });
        assertThat(bundle.feedbackResponses()).singleElement().satisfies(response -> {
            assertThat(response.feedbackId()).isEqualTo(delivered);
            assertThat(response.resolution()).isEqualTo("DISAGREE");
            assertThat(response.comment()).isEqualTo("The tests already say it.");
        });
        assertThat(mapper.writeValueAsString(bundle))
                .doesNotContain(
                        "someone else's work",
                        "redacted",
                        "Another member",
                        "Withdrawn",
                        "Never posted",
                        "Not delivered",
                        "Replaced words",
                        "another member",
                        "The wording was wrong");
    }

    @Test
    void shouldExportOnlyTheAccountsOwnFlagsAndReplaceAnErasedReadersName() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        long workspace = scenario.workspace().getId();
        var reader = data.member(workspace);
        long readerId = Objects.requireNonNull(reader.getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        UUID feedback = feedback(result, developer, "DELIVERED", "One piece of feedback.", AT);
        UUID flag = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback_flag(id,workspace_id,feedback_id,note,created_at,reader_count)
            VALUES(:id,:ws,:feedback,'Check the source.',:at,2)
            """)
                .param("id", flag)
                .param("ws", workspace)
                .param("feedback", feedback)
                .param("at", Timestamp.from(AT))
                .update();
        jdbc.sql("INSERT INTO feedback_flag_reader(flag_id,workspace_id,account_id) VALUES" + " (:id,:ws,:reader)")
                .param("id", flag)
                .param("ws", workspace)
                .param("reader", readerId)
                .update();

        var bundle = assembler
                .assemble(developer)
                .withErasableSources(
                        List.of(),
                        List.of(),
                        new ExportBundle.ErasableFeedback(List.of(), List.of(), feedbackExport.flags(developer)),
                        null,
                        List.of());
        assertThat(bundle.feedbackFlags()).singleElement().satisfies(entry -> {
            assertThat(entry.feedbackId()).isEqualTo(feedback);
            assertThat(entry.note()).isEqualTo("Check the source.");
            assertThat(entry.readers()).containsExactly(reader.getDisplayName(), "a former admin");
        });
        assertThat(feedbackExport.flags(readerId)).isEmpty();
    }

    private UUID conversation(long workspace, long account) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)
            VALUES(:id,:ws,:account,:at,:at)
            """)
                .param("id", id)
                .param("ws", workspace)
                .param("account", account)
                .param("at", Timestamp.from(AT))
                .update();
        return id;
    }

    private long workspaceOf(UUID conversation) {
        return jdbc.sql("SELECT workspace_id FROM conversation WHERE id=:id")
                .param("id", conversation)
                .query(Long.class)
                .single();
    }

    private UUID entry(UUID conversation, String kind, String text, @Nullable Instant redactedAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                      payload, created_at, redacted_at)
            VALUES (:id, :ws, :conversation, (SELECT account_id FROM conversation WHERE id = :conversation), :seq,
                    :kind, 'APP', :text,
                    jsonb_build_object('type', 'message', 'id', 'pi-' || :id, 'message',
                        jsonb_build_object('role', CASE :kind WHEN 'USER' THEN 'user' WHEN 'ANSWER' THEN 'assistant'
                            ELSE 'toolResult' END, 'toolName', 'read', 'toolCallId', 'call-' || :id,
                            'content', jsonb_build_array(jsonb_build_object('type', 'text', 'text', :text)))),
                    :at, :redacted)
            """)
                .param("id", id)
                .param("ws", workspaceOf(conversation))
                .param("conversation", conversation)
                .param("seq", ++seq)
                .param("kind", kind)
                .param("text", text)
                .param("at", Timestamp.from(AT.plusSeconds(seq)))
                .param("redacted", redactedAt == null ? null : Timestamp.from(redactedAt))
                .update();
        return id;
    }

    private UUID feedback(Result result, long developer, String state, String body, @Nullable Instant deliveredAt) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,:developer,'ON_WORK',:state,:body,:at,:delivered)
            """)
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", developer)
                .param("state", state)
                .param("body", body)
                .param("at", Timestamp.from(AT))
                .param("delivered", deliveredAt == null ? null : Timestamp.from(deliveredAt))
                .update();
        return id;
    }

    /** The completed turn and the answer whose show_feedback call showed a card. */
    private record Card(UUID turn, UUID answer) {}

    private Card cardAnswer(UUID conversation, UUID feedback, String text, String cardWords) {
        long workspace = workspaceOf(conversation);
        UUID turn = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        jdbc.sql(ConversationTurnRunRows.insert(run, workspace, conversation, "DONE", 1))
                .update();
        jdbc.sql("""
            INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,attempt,
                                          run_id,created_at,finished_at)
            VALUES(:id,:ws,:conversation,(SELECT account_id FROM conversation WHERE id = :conversation),:request,
                   'DONE','APP',1,:run,:at,:at)
            """)
                .param("id", turn)
                .param("ws", workspace)
                .param("conversation", conversation)
                .param("request", "request-" + turn)
                .param("run", run)
                .param("at", Timestamp.from(AT))
                .update();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, turn_id, seq, kind, surface,
                                            text, payload, created_at)
            VALUES (:id, :ws, :conversation, (SELECT account_id FROM conversation WHERE id = :conversation), :turn,
                    :seq, 'ANSWER', 'APP', :text,
                    jsonb_build_object('type', 'message', 'id', 'pi-' || :id, 'message', jsonb_build_object(
                        'role', 'assistant', 'content', jsonb_build_array(
                            jsonb_build_object('type', 'text', 'text', :text),
                            jsonb_build_object('type', 'toolCall', 'id', 'call-' || :id, 'name', 'show_feedback',
                                'arguments', jsonb_build_object('feedbackId', :feedback, 'text', :card))))),
                    :at)
            """)
                .param("id", id)
                .param("ws", workspace)
                .param("conversation", conversation)
                .param("turn", turn)
                .param("seq", ++seq)
                .param("text", text)
                .param("feedback", feedback.toString())
                .param("card", cardWords)
                .param("at", Timestamp.from(AT.plusSeconds(seq)))
                .update();
        jdbc.sql("""
            INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, turn_id, seq, kind, surface,
                                            text, payload, created_at)
            VALUES (:result, :ws, :conversation, (SELECT account_id FROM conversation WHERE id = :conversation), :turn,
                    :seq, 'TOOL_RESULT', 'APP', '',
                    jsonb_build_object('type', 'message', 'id', 'pi-' || :result, 'message', jsonb_build_object(
                        'role', 'toolResult', 'toolCallId', 'call-' || :id, 'toolName', 'show_feedback',
                        'isError', false, 'content', jsonb_build_array(
                            jsonb_build_object('type', 'text', 'text', 'Shown')))),
                    :at)
            """)
                .param("result", UUID.randomUUID())
                .param("id", id)
                .param("ws", workspace)
                .param("conversation", conversation)
                .param("turn", turn)
                .param("seq", ++seq)
                .param("at", Timestamp.from(AT.plusSeconds(seq)))
                .update();
        return new Card(turn, id);
    }

    private void chatTurn(UUID feedback, long workspace, int position, Card card) {
        jdbc.sql("""
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,state,conversation_turn_id,
                                      conversation_entry_id,created_at,posted_at)
            VALUES(:id,:ws,:feedback,'CHAT_TURN',:position,:body,'POSTED',:turn,:answer,:at,:at)
            """)
                .param("id", UUID.randomUUID())
                .param("body", CARD_WORDS)
                .param("ws", workspace)
                .param("feedback", feedback)
                .param("position", position)
                .param("turn", card.turn())
                .param("answer", card.answer())
                .param("at", Timestamp.from(AT))
                .update();
    }

    private void copy(UUID feedback, long workspace, int position, String state, String body) {
        boolean posted = state.equals("POSTED");
        jdbc.sql("""
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,path,body,state,created_at,posted_at)
            VALUES(:id,:ws,:feedback,'FILE_NOTE',:position,'src/Example.java',:body,:state,:at,:posted)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", workspace)
                .param("feedback", feedback)
                .param("position", position)
                .param("body", body)
                .param("state", state)
                .param("at", Timestamp.from(AT))
                .param("posted", posted ? Timestamp.from(AT.plusSeconds(10)) : null)
                .update();
    }

    private void response(UUID feedback, long workspace, String resolution, String comment) {
        jdbc.sql("""
            INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,comment,created_at)
            VALUES(:id,:ws,:feedback,:resolution,:comment,:at)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", workspace)
                .param("feedback", feedback)
                .param("resolution", resolution)
                .param("comment", comment)
                .param("at", Timestamp.from(AT.plusSeconds(20)))
                .update();
    }
}
