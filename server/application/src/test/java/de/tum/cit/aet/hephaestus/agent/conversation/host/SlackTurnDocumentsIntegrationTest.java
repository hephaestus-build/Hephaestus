package de.tum.cit.aet.hephaestus.agent.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agent.context.providers.conversation.DeliveredFeedbackContentSource;
import de.tum.cit.aet.hephaestus.agent.context.providers.conversation.ResultHistoryContentSource;
import de.tum.cit.aet.hephaestus.agent.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.agent.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.conversation.Conversation;
import de.tum.cit.aet.hephaestus.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.integration.slack.preferences.SlackPersonalContextService;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.json.JsonMapper;

@TestPropertySource(
        properties = {
            "hephaestus.integration.slack.enabled=true",
            "hephaestus.integration.slack.signing-secret=test-signing-secret",
        })
class SlackTurnDocumentsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String MARKER = "personal-context-42b7";
    private static final String ASK = "What should I do next?";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private SlackPersonalContextService personalContext;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewLookupData lookup;

    @Autowired
    private ItemRepository items;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JsonMapper json;

    private final String team = "TDOCS" + System.nanoTime();
    private final UUID feedbackId = UUID.randomUUID();
    private UUID resultId;
    private Conversation main;
    private ConversationTurnContexts contexts;
    private long workspace;
    private long account;

    @BeforeEach
    void seedHistory() {
        var scenario = data.scenario();
        workspace = scenario.workspace().getId();
        account = Objects.requireNonNull(scenario.account().getId());
        var ref = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        var work = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                items.findByIdAndWorkspaceId(ref.itemId(), workspace).orElseThrow());
        Instant at = Instant.now().minusSeconds(60);
        var result = data.result(work, ResultOutcome.NOT_MET, at, at, MARKER);
        resultId = result.getId();
        UUID job = data.job(result);
        var detail = json.createObjectNode();
        detail.set("custody", json.valueToTree(new HistoryCustody(true, false, List.of(), List.of(), List.of(job))));
        // Only capture writes custody receipts. Keep the guard on for every other write.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review_item SET job_id=?,detail=detail||CAST(? AS jsonb) WHERE workspace_id=? AND"
                            + " result_id=?",
                    job,
                    detail.toString(),
                    workspace,
                    resultId);
        });
        jdbc.update(
                "INSERT INTO"
                        + " feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,created_at,delivered_at)"
                        + " VALUES(?,?,?,?,?,'PRACTICE_PAGE','DELIVERED',?,?,?)",
                feedbackId,
                workspace,
                result.getReviewId(),
                result.getItemId(),
                account,
                MARKER,
                Timestamp.from(at),
                Timestamp.from(at));
        jdbc.update(
                "INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                FeedbackIds.basis(feedbackId, resultId, null),
                workspace,
                feedbackId,
                resultId,
                account);
        ConversationTurnFixtures.connectSlack(beans, scenario.workspace(), account, team);
        main = conversations.findOrCreateMain(workspace, account);
        contexts = ConversationTurnFixtures.contexts(beans);
    }

    @Test
    void shouldUseOnlyWorkspaceDocumentsWithoutAGrant() throws IOException {
        assertRestricted(slack(team, "D1", "1.0"));
    }

    @Test
    void shouldUseOnlyWorkspaceDocumentsWhileARevocationHoldsTheGrant() throws Exception {
        grant();
        var turn = slack(team, "D1", "1.0");
        var writer = HeldTransaction.holdIn(transactions, jdbc, () -> personalContext.revoke(workspace, account));
        var read = CompletableFuture.supplyAsync(() -> contexts.context(turn).context());
        writer.commitAfter(read, () -> assertThat(read).isDone());
        assertRestrictedArchive(read.get());
    }

    @Test
    void shouldWithholdAnArchiveAndFetchWhenTheGrantEndsBeforeHandoff() {
        grant();
        var turn = slack(team, "D1", "1.0");
        var prepared = contexts.context(turn);
        var fetched = contexts.document(turn, DeliveredFeedbackContentSource.resourceOf(feedbackId))
                .orElseThrow();

        personalContext.revoke(workspace, account);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> contexts.bindSources(turn, prepared)))
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(503));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> contexts.bindFetch(turn, fetched)))
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(503));
    }

    @Test
    void shouldStopReadingPersonalDocumentsWhenTheGrantEnds() throws IOException {
        grant();
        var first = slack(team, "D1", "1.0");
        assertPersonal(first);
        personalContext.revoke(workspace, account);
        assertThat(contexts.document(first, DeliveredFeedbackContentSource.resourceOf(feedbackId)))
                .isEmpty();
        turns.end(
                workspace,
                first.turnId(),
                first.attempt(),
                first.runId(),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), ASK),
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Done.")),
                        null,
                        null));
        assertRestricted(slack(team, "D1", "2.0"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepPersonalDocumentsInTheAppRegardlessOfTheGrant(boolean granted) throws IOException {
        if (granted) grant();
        assertPersonal(attempt(ConversationTurnStarts.askAndStart(beans, metrics, workspace, main.getId(), ASK)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"C1", "G1", "D2"})
    void shouldRefuseAGrantOutsideTheBoundDirectMessage(String channel) throws IOException {
        grant();
        assertRestricted(slack(team, channel, "1.0"));
    }

    @Test
    void shouldRefuseAGrantForAnotherTeam() throws IOException {
        grant();
        assertRestricted(slack("TOTHER", "D1", "1.0"));
    }

    private void grant() {
        personalContext.grant(workspace, account, SlackPersonalContextGrant.TERMS_VERSION);
    }

    private TurnAttempt slack(String teamId, String channel, String ts) {
        turns.submit(
                workspace,
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK, ASK, "slack:" + teamId + ":" + channel + ":" + ts, ts, null));
        return attempt(ConversationTurnStarts.start(
                        beans, ConversationTurnStarts.admitting(beans, metrics), workspace, main.getId())
                .orElseThrow()
                .turn());
    }

    private TurnAttempt attempt(ConversationTurn turn) {
        return new TurnAttempt(
                turn.getId(),
                workspace,
                account,
                main.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()));
    }

    private void assertRestricted(TurnAttempt turn) throws IOException {
        assertRestrictedArchive(contexts.context(turn).context());
        assertThat(contexts.admitsResult(turn, resultId)).isFalse();
        assertThat(contexts.document(turn, DeliveredFeedbackContentSource.resourceOf(feedbackId)))
                .isEmpty();
        assertThat(contexts.document(turn, ResultHistoryContentSource.resourceOf(resultId)))
                .isEmpty();
    }

    private void assertRestrictedArchive(ConversationTurnContexts.Context context) throws IOException {
        var files = documents(context);
        assertThat(files).containsOnlyKeys("inputs/context/practice_catalog.json", "inputs/context/workspace.json");
        var description = json.readTree(Objects.requireNonNull(files.get("inputs/context/workspace.json")));
        assertThat(description.propertyNames()).containsExactly("workspace");
        assertThat(description.path("workspace").propertyNames()).containsExactlyInAnyOrder("slug", "displayName");
        assertThat(files.values()).allSatisfy(text -> assertThat(text).doesNotContain(MARKER));
        assertThat(context.contextFolder()).isFalse();
        assertThat(context.situation())
                .doesNotContain("read INDEX.md", "S5 developer")
                .contains("This turn has no context folder.");
    }

    private void assertPersonal(TurnAttempt turn) throws IOException {
        var context = contexts.context(turn).context();
        var files = documents(context);
        assertThat(files.get(DeliveredFeedbackContentSource.OUTPUT_KEY)).contains(MARKER);
        assertThat(files.get(ResultHistoryContentSource.OUTPUT_KEY)).contains(MARKER);
        assertThat(context.contextFolder()).isTrue();
        assertThat(contexts.document(turn, DeliveredFeedbackContentSource.resourceOf(feedbackId))
                        .orElseThrow()
                        .document())
                .contains(MARKER);
    }

    private static Map<String, String> documents(ConversationTurnContexts.Context context) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        try (var tar = new TarArchiveInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(context.documents())))) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                if (!entry.isDirectory())
                    files.put(entry.getName(), new String(tar.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return files;
    }
}
