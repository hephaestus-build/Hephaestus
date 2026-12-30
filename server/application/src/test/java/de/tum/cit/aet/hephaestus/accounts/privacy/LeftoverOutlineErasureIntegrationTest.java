package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * #5225: an instance-only erasure of an Outline person that completed before rc.17 (rc.20 for Outline documents) can
 * leave rows of that person stored. They are a team-keyed copy in {@code review_item_copied_identity}, its review item,
 * the result that the copy authorizes, the feedback that quotes that result, and an Outline document of the person in
 * another team. The person keeps an {@code ERASED} restriction without a team and without an active request.
 *
 * <p>The fix is an ordinary fresh erasure by an administrator. The detection query of the admin runbook lists the
 * restriction, a fresh instance-only preview of that identity selects the leftover rows, and the erasure deletes them.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class LeftoverOutlineErasureIntegrationTest extends BaseIntegrationTest {
    /** The detection query of the admin runbook (the Revision section of the #5225 design). */
    private static final String DETECTION = """
            SELECT r.provider_id, r.provider_user_key
            FROM identity_restriction r JOIN identity_provider p ON p.id=r.provider_id
            WHERE r.kind='ERASED' AND p.type='OUTLINE' AND r.provider_team_id='' AND r.active_request_id IS NULL
            """;

    /** The stores that hold the leftover rows. */
    private static final List<String> LEFTOVER_STORES =
            List.of("review_item_copied_identity", "review_item", "result", "feedback", "outline_document");

    private static final String COPY_TEAM = "team-1";
    private static final String DOCUMENT_TEAM = "team-2";
    private static final String WORDS = "Leftover Outline words";

    @Autowired
    private ScanReportTestData scans;

    @Autowired
    private ReviewItemRepository members;

    @Autowired
    private ReviewItemCustody custodies;

    @Autowired
    private PersonDataService service;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private record Restriction(
            UUID id, String kind, @Nullable UUID activeRequest) {}

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    /**
     * #5225: the state that a completed instance-only Outline erasure from before rc.17 left. The detection query
     * lists the person. An ordinary instance-only preview of that identity resolves no account and selects the leftover
     * rows. The erasure completes with receipts. It deletes the copy, its review item, the result and the feedback that
     * quotes it, and it erases the words of the Outline document in another team. The restriction stays
     * {@code ERASED}, and the earlier request stays complete: the fresh erasure never resumes it. Another person of the
     * same Outline instance has the same kinds of rows, and the erasure leaves every one of them.
     */
    @Test
    void shouldEraseLeftoverOutlineRowsWhenAnAdministratorErasesTheErasedPersonAgain() {
        String origin = "https://outline-" + UUID.randomUUID().toString().substring(0, 8) + ".example.test";
        long provider = Objects.requireNonNull(providers
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, origin))
                .getId());
        String subject = UUID.randomUUID().toString();
        var erasedRows = leftover(origin, subject);
        var control = leftover(origin, UUID.randomUUID().toString());
        long workspaceId = erasedRows.workspaceId();

        // The earlier erasure completed: its request keeps no scope, and the restriction has no active request.
        var administrator = new Account("Erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long admin = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID earlier = UUID.randomUUID();
        jdbc.sql("INSERT INTO person_data_request(id,administrator_account_id,state,counts_json,completed_json,"
                        + "created_at,expires_at,completed_at,version)"
                        + " VALUES(:id,:admin,'COMPLETE','{}',:receipts,now()-interval '60 days',"
                        + "now()-interval '58 days',now()-interval '60 days',0)")
                .param("id", earlier)
                .param("admin", admin)
                .param(
                        "receipts",
                        "{\"review_item\":{\"count\":0,\"completedAt\":\"2026-10-01T00:00:00Z\","
                                + "\"administratorAccountId\":" + admin + "}}")
                .update();
        UUID restrictionId = UUID.randomUUID();
        jdbc.sql("INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES(:id,:provider,:subject,'','ERASED')")
                .param("id", restrictionId)
                .param("provider", provider)
                .param("subject", subject)
                .update();

        assertThat(jdbc.sql("SELECT team_id FROM review_item_copied_identity"
                                + " WHERE workspace_id=:ws AND subject=:subject")
                        .param("ws", workspaceId)
                        .param("subject", subject)
                        .query(String.class)
                        .single())
                .isEqualTo(COPY_TEAM);
        assertThat(jdbc.sql("SELECT count(*) FROM review_item WHERE workspace_id=:ws AND review_id=:review"
                                + " AND job_id IS NULL AND jsonb_exists(detail->'custody'->'sourceJobIds',:job)")
                        .param("ws", workspaceId)
                        .param("review", erasedRows.review())
                        .param("job", erasedRows.job().toString())
                        .query(Long.class)
                        .single())
                .isOne();
        assertThat(detected()).contains(provider + ":" + subject);

        // The runbook: an ordinary instance-only preview of the identity.
        var identity = new PersonIdentity(provider, subject, null);
        var preview = service.preview(admin, null, List.of(identity)).request();
        UUID id = preview.getId();
        var scope = json.readValue(Objects.requireNonNull(preview.getScopeJson()), PersonScope.class);
        assertThat(scope.accountId()).isNull();
        assertThat(scope.outlineDocumentIds()).contains(erasedRows.document());
        var counts = counts(preview.getCountsJson());
        for (String store : LEFTOVER_STORES)
            assertThat(counts)
                    .as(store)
                    .hasEntrySatisfying(store, count -> assertThat(count).isPositive());

        service.requestErasure(id, admin, true, false);

        // The admission reuses the restriction and makes this request its owner.
        assertThat(restriction(provider, subject)).isEqualTo(new Restriction(restrictionId, "ERASED", id));

        service.run(id);

        var done = service.get(id).request();
        assertThat(done.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var receipts = PersonDataStoreReceipt.read(json, done.getCompletedJson());
        assertThat(receipts).containsKeys(LEFTOVER_STORES.toArray(String[]::new));
        for (String store : List.of("review_item", "result", "feedback", "outline_document"))
            assertThat(receipts)
                    .as(store)
                    .hasEntrySatisfying(
                            store, receipt -> assertThat(receipt.count()).isPositive());
        // The copy, its review item, the result and the feedback go through the team-less copy match
        // (CopiedIdentityMatch): the copy names COPY_TEAM, and the request names no team.
        assertThat(rows(erasedRows)).containsOnly(0L);
        // The document goes through its own person keys (OutlinePersonSubjects), not through
        // the copy match, so it cannot prove that match. It proves that a request without a team reaches a document in
        // another team than the copy's.
        // The document is the team's: the erasure takes the person off it and keeps its words.
        var erased = documents.findById(erasedRows.document()).orElseThrow();
        assertThat(erased.getTitle()).isEqualTo(WORDS);
        assertThat(erased.getBodyMarkdown()).isEqualTo(WORDS);
        assertThat(erased.getCreatedBySubject()).isNull();
        assertThat(erased.getUpdatedBySubject()).isNull();
        assertThat(erased.getCollaboratorSubjects()).isNullOrEmpty();
        assertThat(restriction(provider, subject)).isEqualTo(new Restriction(restrictionId, "ERASED", null));
        assertThat(jdbc.sql("SELECT state FROM person_data_request WHERE id=:id")
                        .param("id", earlier)
                        .query(String.class)
                        .single())
                .isEqualTo("COMPLETE");

        // The other person of the same instance keeps every row.
        assertThat(rows(control)).as("the other person's rows").containsOnly(1L);
        var kept = documents.findById(control.document()).orElseThrow();
        assertThat(kept.getBodyMarkdown()).isEqualTo(WORDS);
        assertThat(kept.getTitle()).isEqualTo(WORDS);
        assertThat(kept.getCreatedBySubject()).isEqualTo(control.subject());
        assertThat(kept.getUpdatedBySubject()).isEqualTo(control.subject());
        assertThat(kept.getCollaboratorSubjects()).containsExactly(control.subject());

        // The query still lists the restriction, which is never deleted. A new preview shows only the rows that an
        // erasure keeps, as the runbook's check says, and the request that erased this person.
        assertThat(detected()).contains(provider + ":" + subject);
        var again =
                counts(service.preview(admin, null, List.of(identity)).request().getCountsJson());
        for (String store : LEFTOVER_STORES)
            assertThat(again)
                    .as(store)
                    .hasEntrySatisfying(store, count -> assertThat(count).isZero());
        assertThat(again.entrySet().stream()
                        .filter(e -> e.getValue() != 0)
                        .map(Map.Entry::getKey)
                        .toList())
                .as("Stores the new preview still lists: %s", again)
                .filteredOn(store -> !store.equals("person_data_request"))
                .isSubsetOf(AccountErasureIntegrationTest.RETAINED_AFTER_ERASURE);
    }

    /**
     * #5225: the detection query lists only a completed instance-only Outline erasure. It leaves out a restriction that
     * an active request owns, a team-keyed erasure, a {@code HIDE_PUBLIC} restriction, and an erasure on another
     * provider. Only an Outline request without a team covers the person in every team.
     */
    @Test
    void shouldListOnlyCompletedInstanceOnlyOutlineErasuresWhenTheDetectionQueryRuns() {
        String key = UUID.randomUUID().toString().substring(0, 8);
        long outline = Objects.requireNonNull(providers
                .saveAndFlush(
                        new IdentityProvider(IdentityProviderType.OUTLINE, "https://outline-" + key + ".example.test"))
                .getId());
        long gitlab = Objects.requireNonNull(providers
                .saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab-" + key + ".example.test"))
                .getId());
        UUID failed = UUID.randomUUID();
        jdbc.sql("INSERT INTO person_data_request(id,state,counts_json,completed_json,created_at,expires_at,"
                        + "failure_code,version)"
                        + " VALUES(:id,'FAILED','{}','{}',now(),now()+interval '2 days','STORE_ERASURE_FAILED',0)")
                .param("id", failed)
                .update();
        restrict(outline, "completed", "", "ERASED");
        restrict(outline, "resumable", "", "ERASED");
        jdbc.sql("UPDATE identity_restriction SET active_request_id=:request"
                        + " WHERE provider_id=:provider AND provider_user_key='resumable'")
                .param("request", failed)
                .param("provider", outline)
                .update();
        restrict(outline, "team-erased", COPY_TEAM, "ERASED");
        restrict(outline, "hidden", "", "HIDE_PUBLIC");
        restrict(gitlab, "gitlab-erased", "", "ERASED");

        assertThat(detected())
                .contains(outline + ":completed")
                .doesNotContain(
                        outline + ":resumable",
                        outline + ":team-erased",
                        outline + ":hidden",
                        gitlab + ":gitlab-erased");
    }

    /** The rows that one Outline person's copy left in a workspace of its own. */
    private record Leftover(
            String subject, long workspaceId, UUID review, UUID result, UUID feedback, long document, UUID job) {}

    /**
     * A completed scan whose judged file copied the Outline person {@code subject} under {@link #COPY_TEAM}, with its
     * result, delivered feedback that quotes the result, and the person's document in {@link #DOCUMENT_TEAM}. Job
     * retention already removed the job, so only the copy custody keeps its id.
     */
    private Leftover leftover(String origin, String subject) {
        var scenario = scans.scenario();
        var scan = scans.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(3600));
        // The feedback below quotes the result, and a feedback basis names the result's own developer.
        long developer = Objects.requireNonNull(scenario.owner().account().getId());
        var result = scans.result(scenario, scan, developer);
        long workspaceId = scan.getWorkspaceId();

        // The capture copied the Outline person under a team, as the copy custody records it.
        var member = members.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        workspaceId, scan.getId(), result.getPracticeId(), result.getItemId())
                .orElseThrow();
        UUID job = Objects.requireNonNull(member.getJobId());
        var detail = (ObjectNode) Objects.requireNonNull(member.getDetail()).deepCopy();
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> custodies.record(
                        member,
                        detail,
                        new HistoryCustody(
                                true,
                                false,
                                List.of(new PersonCopyIdentity("OUTLINE", origin, subject, COPY_TEAM)),
                                List.of(),
                                List.of(job))));
        member.setDetail(detail);
        members.saveAndFlush(member);
        // Job retention removed the job, which clears the review item's pointer; the custody keeps the job id.
        jdbc.sql("UPDATE review_item SET job_id=NULL WHERE workspace_id=:ws AND job_id=:job")
                .param("ws", workspaceId)
                .param("job", job)
                .update();
        jdbc.sql("DELETE FROM review_job WHERE workspace_id=:ws AND id=:job")
                .param("ws", workspaceId)
                .param("job", job)
                .update();

        // Delivered feedback that quotes the result.
        UUID feedback = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                                + "created_at,delivered_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','DELIVERED',:body,now(),now())")
                .param("id", feedback)
                .param("ws", workspaceId)
                .param("review", scan.getId())
                .param("item", result.getItemId())
                .param("developer", developer)
                .param("body", WORDS)
                .update();
        jdbc.sql("INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:result,:developer,0)")
                .param("id", UUID.randomUUID())
                .param("ws", workspaceId)
                .param("feedback", feedback)
                .param("result", result.getId())
                .param("developer", developer)
                .update();

        // An Outline document of the person in another team than the copy's.
        var connection = new Connection(
                scenario.owner().workspace().getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig(origin, DOCUMENT_TEAM));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        var document = new OutlineDocument();
        document.setWorkspaceId(workspaceId);
        document.setConnectionId(connection.getId());
        document.setDocumentId(UUID.randomUUID().toString());
        document.setCollectionId(UUID.randomUUID().toString());
        document.setTitle(WORDS);
        document.setBodyMarkdown(WORDS);
        document.setCreatedBySubject(subject);
        document.setUpdatedBySubject(subject);
        document.setCollaboratorSubjects(List.of(subject));
        documents.saveAndFlush(document);
        return new Leftover(subject, workspaceId, scan.getId(), result.getId(), feedback, document.getId(), job);
    }

    /** The count of the copy, its review's items, the result and the feedback of {@code rows}, in that order. */
    private List<Long> rows(Leftover rows) {
        return List.of(
                count(
                        "SELECT count(*) FROM review_item_copied_identity WHERE workspace_id=:ws AND subject=:key",
                        rows.workspaceId(),
                        rows.subject()),
                Math.min(
                        1L,
                        count(
                                "SELECT count(*) FROM review_item WHERE workspace_id=:ws AND review_id=CAST(:key AS uuid)",
                                rows.workspaceId(),
                                rows.review().toString())),
                count(
                        "SELECT count(*) FROM result WHERE workspace_id=:ws AND id=CAST(:key AS uuid)",
                        rows.workspaceId(),
                        rows.result().toString()),
                count(
                        "SELECT count(*) FROM feedback WHERE workspace_id=:ws AND id=CAST(:key AS uuid)",
                        rows.workspaceId(),
                        rows.feedback().toString()));
    }

    private List<String> detected() {
        return jdbc.sql(DETECTION)
                .query((rs, row) -> rs.getLong(1) + ":" + rs.getString(2))
                .list();
    }

    private Restriction restriction(long provider, String subject) {
        return jdbc.sql("SELECT id,kind,active_request_id FROM identity_restriction"
                        + " WHERE provider_id=:provider AND provider_user_key=:subject AND provider_team_id=''")
                .param("provider", provider)
                .param("subject", subject)
                .query((rs, row) -> new Restriction(
                        Objects.requireNonNull(rs.getObject(1, UUID.class)),
                        Objects.requireNonNull(rs.getString(2)),
                        rs.getObject(3, UUID.class)))
                .single();
    }

    private void restrict(long provider, String subject, String team, String kind) {
        jdbc.sql("INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES(:id,:provider,:subject,:team,:kind)")
                .param("id", UUID.randomUUID())
                .param("provider", provider)
                .param("subject", subject)
                .param("team", team)
                .param("kind", kind)
                .update();
    }

    private Map<String, Long> counts(String countsJson) {
        return json.readValue(countsJson, new TypeReference<Map<String, Long>>() {});
    }

    private long count(String sql, long workspaceId, String key) {
        return Objects.requireNonNull(jdbc.sql(sql)
                .param("ws", workspaceId)
                .param("key", key)
                .query(Long.class)
                .single());
    }
}
