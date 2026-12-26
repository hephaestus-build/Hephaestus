package de.tum.cit.aet.hephaestus.operations.research;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.consent.ResearchConsentTestSupport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery.ResearchQuestion;
import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.ResearchVersion;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.ShippedDefinition;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.CopiedRows;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The dataset of one fixed history has the bytes that commit 2e4546483b1 wrote for it, when Reviews and the Mentor still
 * implemented an interface of Instance.
 */
class RecordedDatasetIntegrationTest extends BaseIntegrationTest {
    private static final long WORKSPACE = 9_100_000_001L;
    private static final long AGREED = 9_100_000_011L;
    private static final long ALSO_AGREED = 9_100_000_012L;
    private static final long NEVER_ASKED = 9_100_000_013L;
    private static final long WITHDREW = 9_100_000_014L;
    private static final long PULL_REQUEST = 9_100_000_021L;
    private static final long OTHER_PULL_REQUEST = 9_100_000_022L;
    private static final long SHIPPED = 9_100_000_031L;
    private static final long OWN = 9_100_000_032L;
    private static final long SHIPPED_VERSION = 9_100_000_041L;
    private static final long OWN_VERSION = 9_100_000_042L;
    private static final Instant FROM = Instant.parse("2024-04-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2024-10-01T00:00:00Z");
    private static final Instant AT = Instant.parse("2024-06-15T22:30:00Z");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ResearchDatasetRepository datasetRows;

    @Autowired
    private ResearchResults results;

    @Autowired
    private MentorFigures mentor;

    @Autowired
    private Reviews reviews;

    @Autowired
    private Practices practices;

    @Autowired
    private WorkItems workItems;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JsonMapper mapper;

    private ResearchDatasetReader reader() {
        return new ResearchDatasetReader(
                datasetRows,
                ResearchConsentTestSupport.forOrganization(context, "AET"),
                results,
                mentor,
                reviews,
                practices,
                workItems);
    }

    @Test
    void shouldWriteTheRecordedBytes() throws IOException {
        var template = new TransactionTemplate(transactions);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        String file = Objects.requireNonNull(template.execute(status -> {
            status.setRollbackOnly();
            history();
            return file(reader().read(WORKSPACE, FROM, TO));
        }));

        Files.createDirectories(Path.of("build/before"));
        Files.writeString(Path.of("build/before/research-dataset.txt"), file);
        assertThat(file).doesNotContain("our-own-practice");
        assertThat(file)
                .isEqualTo(new ClassPathResource("before/research-dataset.txt")
                        .getContentAsString(StandardCharsets.UTF_8));
    }

    /** The file without what changes between two runs or two releases: the day of the export and the shipped texts. */
    private String file(ResearchSnapshot read) {
        var shipped = read.rows().bundle();
        var bundle = new BundleMatch(
                shipped.practices(),
                shipped.versions().stream()
                        .map(version ->
                                new ResearchVersion(version.id(), version.practiceId(), "digest-" + version.id()))
                        .toList(),
                Map.of("shipped-practice", new ShippedDefinition("digest-" + SHIPPED_VERSION, "Keep it small.")));
        var snapshot = new ResearchSnapshot(
                read.workspaceId(),
                TO,
                new ResearchQuestion("notice", "AET"),
                read.grants(),
                read.rows().withBundle(bundle));
        var assembled = ResearchDatasetAssembler.assemble(
                snapshot,
                new UUID(0, 1),
                FROM,
                TO,
                TO.plusSeconds(86_400),
                1,
                new ResearchDataset.StandardSource("catalog", "1.0.0", "RELEASE", null),
                ResearchPseudonyms.withKey(new byte[32]));
        return new String(mapper.writeValueAsBytes(assembled.dataset()), StandardCharsets.UTF_8);
    }

    private void history() {
        var seeded = data.scenario();
        long seededWorkspace = Objects.requireNonNull(seeded.workspace().getId());
        long seededPerson = Objects.requireNonNull(seeded.account().getId());
        long seededPractice = Objects.requireNonNull(seeded.practice().getId());
        Result result = data.result(seeded, ResultOutcome.NOT_MET, AT);
        UUID feedback =
                new TeamReviewRows(jdbc).feedback(result.getReviewId(), result, "ON_WORK", "DELIVERED", null, true);
        var rows = new CopiedRows(jdbc);

        rows.copy("workspace", Map.of("id", seededWorkspace), Map.of("id", WORKSPACE, "slug", "recorded-dataset"));
        for (long person : List.of(AGREED, ALSO_AGREED, NEVER_ASKED, WITHDREW)) {
            rows.copy("account", Map.of("id", seededPerson), Map.of("id", person));
            rows.copy(
                    "membership",
                    Map.of("workspace_id", seededWorkspace, "account_id", seededPerson),
                    Map.of("workspace_id", WORKSPACE, "account_id", person));
        }
        decide(AGREED, true, "2024-01-01T00:00:00Z");
        decide(ALSO_AGREED, true, "2024-01-01T00:00:00Z");
        decide(WITHDREW, true, "2024-01-01T00:00:00Z");
        decide(WITHDREW, false, "2024-07-01T00:00:00Z");
        for (long item : List.of(PULL_REQUEST, OTHER_PULL_REQUEST)) {
            rows.copy(
                    "item",
                    Map.of("id", Objects.requireNonNull(seeded.item().getId())),
                    Map.of("id", item, "workspace_id", WORKSPACE, "source_id", item));
        }
        var ownPractice = new HashMap<String, @Nullable Object>(Map.of(
                "id", OWN, "workspace_id", WORKSPACE, "slug", "our-own-practice", "current_version_id", OWN_VERSION));
        rows.copy("practice", Map.of("id", seededPractice), ownPractice);
        rows.copy(
                "practice",
                Map.of("id", seededPractice),
                Map.of(
                        "id",
                        SHIPPED,
                        "workspace_id",
                        WORKSPACE,
                        "slug",
                        "renamed-here",
                        "current_version_id",
                        SHIPPED_VERSION,
                        "catalog_slug",
                        "shipped-practice",
                        "catalog_base",
                        Map.of()));
        for (var version : Map.of(SHIPPED_VERSION, SHIPPED, OWN_VERSION, OWN).entrySet()) {
            rows.copy(
                    "practice_version",
                    Map.of("practice_id", seededPractice),
                    Map.of("id", version.getKey(), "practice_id", version.getValue(), "workspace_id", WORKSPACE));
        }

        var history = new History(rows, result, feedback);
        // Ada's review of two practices: one gave a result with a problem, one was held back.
        history.review(1, AT);
        history.assigned(1, SHIPPED, SHIPPED_VERSION, "DONE", null);
        history.assigned(1, OWN, OWN_VERSION, "WITHHELD", "CONSENT_WITHHELD");
        history.result(1, 1, AGREED, PULL_REQUEST, SHIPPED, SHIPPED_VERSION, AT);
        history.problem(1, 1);
        // The second person's result ended, and rests on the workspace's own practice.
        history.review(2, AT.plusSeconds(86_400));
        history.assigned(2, OWN, OWN_VERSION, "DONE", null);
        history.result(2, 2, ALSO_AGREED, OTHER_PULL_REQUEST, OWN, OWN_VERSION, AT.plusSeconds(86_400));
        jdbc.sql(
                        "UPDATE result SET evidence_version = 0, item_version = NULL, coverage = NULL, ended_at = ?::timestamptz,"
                                + " end_reason = 'REPLACED' WHERE workspace_id = ? AND id = ?")
                .params("2024-08-01T00:00:00Z", WORKSPACE, History.id(3, 2))
                .update();
        // Results of people without a grant, at the end of the window, and of a team review.
        history.review(3, AT);
        history.assigned(3, SHIPPED, SHIPPED_VERSION, "DONE", null);
        history.result(3, 3, NEVER_ASKED, PULL_REQUEST, SHIPPED, SHIPPED_VERSION, AT);
        history.result(4, 3, WITHDREW, OTHER_PULL_REQUEST, SHIPPED, SHIPPED_VERSION, AT);
        history.review(4, TO);
        history.assigned(4, SHIPPED, SHIPPED_VERSION, "DONE", null);
        history.result(5, 4, AGREED, OTHER_PULL_REQUEST, SHIPPED, SHIPPED_VERSION, TO);
        history.review(5, AT);
        history.assigned(5, OWN, OWN_VERSION, "DONE", null);
        history.result(6, 5, AGREED, OTHER_PULL_REQUEST, OWN, OWN_VERSION, AT);
        jdbc.sql("UPDATE review SET audience = 'TEAM', audience_team_id = ? WHERE workspace_id = ? AND id = ?")
                .params(new UUID(9, 9), WORKSPACE, History.id(1, 5))
                .update();

        history.feedback(1, 1, AGREED, 1, true, null);
        history.feedback(2, 1, AGREED, 1, false, "REACTED_DISAGREE");
        jdbc.sql("UPDATE feedback SET replaces_id = ? WHERE workspace_id = ? AND id = ?")
                .params(History.id(5, 1), WORKSPACE, History.id(5, 2))
                .update();
        // Its basis is the result of somebody who never agreed, so all of it stays out.
        history.feedback(3, 3, AGREED, 3, true, null);
        history.feedback(4, 3, NEVER_ASKED, 3, true, null);
        history.feedback(5, 5, AGREED, 6, true, null);
        jdbc.sql("INSERT INTO feedback_decision(id, workspace_id, feedback_id, action, decided_at)"
                        + " VALUES (?, ?, ?, 'WITHDRAW', ?::timestamptz)")
                .params(new UUID(6, 1), WORKSPACE, History.id(5, 1), "2024-06-20T10:00:00Z")
                .update();
        answer(1, "ADDRESSED", null, "2024-06-17T10:00:00Z");
        answer(2, "DISAGREE", "UNHELPFUL", "2024-06-18T10:00:00Z");
    }

    private void answer(int number, String resolution, @Nullable String usefulness, String at) {
        jdbc.sql("INSERT INTO feedback_response(id, workspace_id, feedback_id, resolution, usefulness, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?::timestamptz)")
                .params(new UUID(7, number), WORKSPACE, History.id(5, 1), resolution)
                .param(usefulness)
                .param(at)
                .update();
    }

    private void decide(long person, boolean granted, String at) {
        jdbc.sql("INSERT INTO consent_decision(account_id, purpose, granted, mechanism, notice_version,"
                        + " research_organization, occurred_at)"
                        + " VALUES (?, 'RESEARCH_PARTICIPATION', ?, 'ACCOUNT_SETTINGS', ?, 'AET', ?::timestamptz)")
                .params(person, granted, ResearchConsentTestSupport.wordingVersion(), at)
                .update();
    }

    /** Rows of Reviews and the Mentor with fixed ids, copied from one real review. */
    private record History(CopiedRows rows, Result seeded, UUID seededFeedback) {
        static UUID id(int kind, int number) {
            return new UUID(kind, number);
        }

        void review(int number, Instant at) {
            rows.copy(
                    "review",
                    Map.of("id", seeded.getReviewId()),
                    Map.of(
                            "id", id(1, number),
                            "workspace_id", WORKSPACE,
                            "item_id", PULL_REQUEST,
                            "ordered_at", at.toString(),
                            "created_at", at.toString(),
                            "admitted_at", at.toString(),
                            "completed_at", at.plusSeconds(7_200).toString()));
        }

        void assigned(int review, long practice, long version, String status, @Nullable String reason) {
            var changed = new HashMap<String, @Nullable Object>();
            changed.put("review_id", id(1, review));
            changed.put("workspace_id", WORKSPACE);
            changed.put("practice_id", practice);
            changed.put("practice_version_id", version);
            changed.put("status", status);
            changed.put("reason", reason);
            rows.copy("review_practice", Map.of("review_id", seeded.getReviewId()), changed);
        }

        void result(int number, int review, long person, long item, long practice, long version, Instant at) {
            rows.copy(
                    "result",
                    Map.of("id", seeded.getId()),
                    Map.of(
                            "id", id(3, number),
                            "review_id", id(1, review),
                            "workspace_id", WORKSPACE,
                            "person_account_id", person,
                            "item_id", item,
                            "practice_id", practice,
                            "practice_version_id", version,
                            "recorded_at", at.toString()));
        }

        void problem(int number, int result) {
            rows.copy(
                    "problem",
                    Map.of("result_id", seeded.getId()),
                    Map.of("id", id(4, number), "result_id", id(3, result), "workspace_id", WORKSPACE));
        }

        void feedback(int number, int review, long person, int result, boolean delivered, @Nullable String stopReason) {
            var changed = new HashMap<String, @Nullable Object>();
            changed.put("id", id(5, number));
            changed.put("workspace_id", WORKSPACE);
            changed.put("review_id", id(1, review));
            changed.put("person_account_id", person);
            changed.put("item_id", PULL_REQUEST);
            changed.put("created_at", AT.toString());
            changed.put("state", delivered ? "DELIVERED" : "WITHHELD");
            changed.put("stop_reason", stopReason);
            if (!delivered) changed.put("delivered_at", null);
            rows.copy("feedback", Map.of("id", seededFeedback), changed);
            rows.copy(
                    "text_source",
                    Map.of("feedback_id", seededFeedback),
                    Map.of(
                            "id", id(8, number),
                            "workspace_id", WORKSPACE,
                            "feedback_id", id(5, number),
                            "result_id", id(3, result),
                            "person_account_id", person));
        }
    }
}
