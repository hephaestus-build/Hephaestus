package de.tum.cit.aet.hephaestus.mentoring.conversation;

import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackHistoryEntry;
import jakarta.persistence.NamedNativeQueries;
import jakarta.persistence.NamedNativeQuery;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.Formula;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;

@NoRepositoryBean
public interface AssessmentSqlFixture extends Repository<Feedback, UUID> {
    @NativeQuery("SELECT r.summary FROM review c, public.\"review_check\" r WHERE r.workspace_id = :workspaceId")
    List<String> summaries(long workspaceId);

    @Query("SELECT r.summary FROM review_check r WHERE r.workspaceId = :workspaceId")
    List<String> summariesByEntity(long workspaceId);

    @Query("SELECT j FROM Review j WHERE j.workspaceId = :workspaceId")
    List<Object> reportByEntity(long workspaceId);

    @Query("SELECT j AS whole FROM Review j WHERE j.workspaceId = :workspaceId")
    List<Object> aliasedReview(long workspaceId);

    @NativeQuery("SELECT r retained FROM review_check r WHERE r.workspace_id = :workspaceId")
    List<Object> implicitlyAliasedCheck(long workspaceId);

    @NativeQuery("SELECT j::text FROM review j WHERE j.workspace_id = :workspaceId")
    List<String> castReview(long workspaceId);

    @NativeQuery(
            "SELECT EXISTS(SELECT 1 FROM review_check r WHERE r.workspace_id = :workspaceId AND r.outcome = 'NOT_MET')")
    boolean hasNegativeOutcome(long workspaceId);

    @NativeQuery("SELECT to_jsonb(j) FROM review j WHERE j.workspace_id = :workspaceId")
    List<String> jsonReview(long workspaceId);

    @NativeQuery("SELECT j.id, j.* FROM review j WHERE j.workspace_id = :workspaceId")
    List<Object[]> wholeReview(long workspaceId);

    @NativeQuery("SELECT ALL * FROM review j WHERE j.workspace_id = :workspaceId")
    List<Object[]> wholeReviewAfterAll(long workspaceId);

    @NativeQuery("SELECT j, c.id FROM review j, feedback c WHERE j.workspace_id = :workspaceId")
    List<Object[]> wholeReviewInCommaJoin(long workspaceId);

    @NativeQuery("SELECT 'a--b', j.\"report\" FROM review j WHERE j.workspace_id = :workspaceId")
    List<Object[]> reportAfterQuotedComment(long workspaceId);

    @NativeQuery("SELECT j.report FROM ONLY (public.\"review\") j WHERE j.workspace_id = :workspaceId")
    List<String> reportFromOnlyRelation(long workspaceId);

    @NativeQuery("""
            SELECT q.o FROM (
                SELECT j.report AS o FROM review "j" WHERE j.workspace_id = :workspaceId
            ) q
            """)
    List<String> reportFromDerivedRelation(long workspaceId);

    @NativeQuery("TABLE review")
    List<Object[]> reviewTable();

    @NativeQuery("""
            SELECT j.report FROM (review j JOIN workspace a ON a.id = j.workspace_id)
            WHERE j.workspace_id = :workspaceId
            """)
    List<String> groupedJoinReport(long workspaceId);

    @NativeQuery("SELECT DISTINCT ON (coalesce(j.id, j.id)) * FROM review j WHERE j.workspace_id = :workspaceId")
    List<Object[]> distinctWholeReview(long workspaceId);

    @NativeQuery("SELECT 1 AS position, * FROM review j WHERE j.workspace_id = :workspaceId")
    List<Object[]> mixedWholeReview(long workspaceId);

    @NativeQuery(
            "SELECT count(*) FROM review_check r WHERE r.workspace_id = :workspaceId AND r.about_account_id = :accountId")
    long countChecks(long workspaceId, long accountId);

    @NativeQuery("SELECT count(*) FROM (SELECT 1 FROM review_check r WHERE r.about_account_id = :accountId) checks")
    long countNestedChecks(long accountId);

    @NativeQuery("SELECT EXISTS(SELECT 1 FROM review_check r WHERE r.about_account_id = :accountId)")
    boolean checkExists(long accountId);

    @NativeQuery("SELECT r.practice_id FROM review_check r WHERE r.about_account_id = :accountId")
    List<Long> checkPractice(long accountId);

    @NativeQuery("SELECT j.status, j.stop_reason FROM review j WHERE j.id = :reviewId")
    List<Object[]> reviewStatus(UUID reviewId);

    @NativeQuery("SELECT jsonb_agg(j ORDER BY j.id) FROM review j WHERE j.workspace_id = :workspaceId")
    List<String> aggregatedReview(long workspaceId);

    @NativeQuery("SELECT j.runtime_pin FROM review j WHERE j.workspace_id = :workspaceId")
    List<String> runtimePinText(long workspaceId);

    @Query("SELECT r.exampleNote FROM review_check r WHERE r.workspaceId = :workspaceId")
    List<String> exampleNotes(long workspaceId);

    @NativeQuery("SELECT r.source_kinds FROM review_check r WHERE r.workspace_id = :workspaceId")
    List<Object> sourceKinds(long workspaceId);

    @Query("SELECT r.stopReason FROM Review r WHERE r.workspaceId = :workspaceId")
    List<Object> recordedStopReason(long workspaceId);

    @NativeQuery("SELECT ARRAY[j] FROM review j WHERE j.workspace_id = :workspaceId")
    List<Object> arrayOfReviews(long workspaceId);

    @NativeQuery("SELECT CASE WHEN j.id = :reviewId THEN j ELSE NULL END FROM review j")
    List<Object> conditionalReview(UUID reviewId);

    @NativeQuery("SELECT public.review.report FROM public.review WHERE workspace_id = :workspaceId")
    List<String> schemaQualifiedReport(long workspaceId);

    @NativeQuery("SELECT report ->> 'reason' FROM review WHERE id = :reviewId")
    String reportProperty(UUID reviewId);

    @NativeQuery("SELECT (SELECT j.report ->> 'reason') FROM review j WHERE j.id = :reviewId")
    String correlatedReport(UUID reviewId);

    @Query("SELECT r.id FROM review_check r WHERE r.workspaceId = :workspaceId AND r.aboutAccountId = :accountId")
    List<UUID> checkIds(long workspaceId, long accountId);

    @Query("SELECT m.reason FROM CheckMark m WHERE m.workspaceId = :workspaceId AND m.checkId = :checkId")
    List<String> markReasons(long workspaceId, UUID checkId);

    @NativeQuery("SELECT j.workspace_id AS report FROM review j WHERE j.id = :reviewId")
    long workspaceAliasedAsReport(UUID reviewId);

    @NativeQuery("SELECT j.workspace_id AS j FROM review j WHERE j.id = :reviewId")
    long workspaceAliasedAsQualifier(UUID reviewId);

    @NativeQuery("SELECT 'it''s report, (cached)' AS label, j.workspace_id FROM review j WHERE j.id = :reviewId")
    List<Object[]> workspaceWithLiteralLabel(UUID reviewId);

    @NativeQuery("SELECT j.workspace_id FROM review j, workspace a WHERE a.id = j.workspace_id AND j.id = :reviewId")
    long workspaceInCommaJoin(UUID reviewId);

    @NativeQuery("SELECT j.workspace_id FROM ONLY (review) j WHERE j.id = :reviewId")
    long workspaceFromOnlyRelation(UUID reviewId);

    @NativeQuery("SELECT q.w FROM (SELECT j.workspace_id AS w FROM review j WHERE j.id = :reviewId) q")
    long workspaceFromDerivedRelation(UUID reviewId);

    @NativeQuery("""
            WITH members AS (SELECT * FROM membership)
            SELECT j.workspace_id FROM review j JOIN members a ON a.workspace_id = j.workspace_id WHERE j.id = :reviewId
            """)
    long workspaceWithUnrelatedWildcard(UUID reviewId);

    @NativeQuery("""
            WITH metadata AS (SELECT 1 AS report)
            SELECT j.workspace_id + m.report FROM review j CROSS JOIN metadata m WHERE j.id = :reviewId
            """)
    long workspaceWithUnrelatedReport(UUID reviewId);

    @NativeQuery("""
            WITH recent_reviews AS (SELECT j.id FROM review j WHERE j.workspace_id = :workspaceId),
            metadata AS (SELECT 1 AS report)
            SELECT j.report FROM metadata j WHERE EXISTS (SELECT 1 FROM recent_reviews)
            """)
    List<Long> workspaceWithShadowedAlias(long workspaceId);

    @NativeQuery("SELECT j.workspace_id FROM review j WHERE j.id = :report")
    long workspaceWithReportParameter(long report);

    @NativeQuery("SELECT count(*) FROM review WHERE audience = 'BOARD'")
    long countBoardReviews();

    abstract class HistoryRow {
        @Formula("(SELECT r.summary FROM review_check r WHERE r.id = check_id)")
        private @Nullable String summary;

        public @Nullable String summary() {
            return summary;
        }
    }

    @NamedNativeQueries(@NamedNativeQuery(name = "assessmentFixture", query = "SELECT j.report FROM review j"))
    final class NestedQueries {}

    final class PublicHistoryReader {
        public void read(FeedbackHistoryEntry delivered) {
            delivered.publicHistory();
        }
    }

    final class RuntimeQuery {
        public void read(NamedParameterJdbcOperations jdbc, String relation) {
            jdbc.queryForList("SELECT report FROM %s".formatted(relation), Map.of(), String.class);
        }
    }

    default void reportByJdbc(NamedParameterJdbcOperations jdbc, long workspaceId) {
        jdbc.queryForList(
                "/* attempt metadata */ SELECT j.report AS stored_report FROM review j WHERE j.workspace_id = :workspaceId",
                Map.of("workspaceId", workspaceId),
                String.class);
    }

    default void workspaceByJdbc(NamedParameterJdbcOperations jdbc, UUID reviewId) {
        jdbc.queryForList(
                "SELECT j.workspace_id FROM review j WHERE j.id = :reviewId", Map.of("reviewId", reviewId), Long.class);
    }

    default void copyRawReportByJdbc(NamedParameterJdbcOperations jdbc, long workspaceId) {
        jdbc.update(
                "INSERT INTO scratch(copy) SELECT j.report FROM review j WHERE j.workspace_id = :workspaceId",
                Map.of("workspaceId", workspaceId));
    }
}
