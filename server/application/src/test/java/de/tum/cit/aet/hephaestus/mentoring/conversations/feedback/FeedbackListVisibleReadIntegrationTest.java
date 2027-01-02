package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDestinationCountDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackFindingCheckDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackFindingPracticeDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.OpenWork;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.context.SecurityContextHolder;

class FeedbackListVisibleReadIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final FeedbackQueryFilter ALL =
            new FeedbackQueryFilter(null, null, null, null, null, null, null, null, null);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackListReadQuery query;

    @Autowired
    private FeedbackReadService details;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private OwnerScope owners;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldSelectOnlyTheSharedFindingOfThisWorkspaceAndFilterByItsPractice() {
        var scenario = data.scenario();
        authenticate(scenario);
        long ws = scenario.workspace().getId();
        var shared = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var personal = data.check(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT);
        data.commentAt(personal, AT);
        assertThat(query.count(ws, ALL, OpenWork.ALL)).isZero();
        data.commentAt(shared, AT);
        var request = PageRequest.ofSize(10);
        var row = query.list(ws, ALL, request, OpenWork.ALL).getContent().getFirst();
        assertThat(row.reviewId()).isEqualTo(shared.getReviewId());
        assertThat(row.deliveredAt()).isEqualTo(AT);
        assertThat(details.detail(ws, row.id(), QuoteAccess.CLOSED)).isEmpty();
        // The read of the comment leaves the transaction, so the caller binds the workspace as a request does.
        var detail = WorkFixtures.inWorkspace(ws, () -> details.detail(ws, row.id(), OpenWork.ALL))
                .orElseThrow();
        assertThat(detail.body()).isNull();
        assertThat(detail.textHidden()).isTrue();
        var finding = detail.finding();
        assertThat(finding.statement()).isEqualTo("A recorded problem");
        assertThat(finding.practices())
                .extracting(FeedbackFindingPracticeDTO::slug)
                .containsExactly(scenario.practice().key());
        assertThat(finding.checks())
                .extracting(FeedbackFindingCheckDTO::id, FeedbackFindingCheckDTO::answer)
                .containsExactly(tuple(shared.getId(), "No"));
        assertThat(query.count(data.inAnotherWorkspace(scenario).workspace().getId(), ALL, OpenWork.ALL))
                .isZero();
        assertThat(query.count(ws, filter(scenario.practice().key()), OpenWork.ALL))
                .isOne();
        assertThat(query.count(ws, filter("unknown-practice"), OpenWork.ALL)).isZero();
        // A Finding can name a practice as its basis, as something to learn, or both.
        fixtureSql.write(rows -> {
            owners.keepWorkspaceJob(ws);
            rows.update("""
                    INSERT INTO reviews.finding_learning(workspace_id,finding_version_id,learning_entry_id,
                        learning_entry_version_id)
                    SELECT workspace_id,finding_version_id,learning_entry_id,learning_entry_version_id
                    FROM reviews.finding_basis WHERE workspace_id=? ON CONFLICT DO NOTHING
                    """, ws);
            assertThat(rows.update("DELETE FROM reviews.finding_basis WHERE workspace_id=?", ws))
                    .isPositive();
        });
        assertThat(query.count(ws, filter(scenario.practice().key()), OpenWork.ALL))
                .isOne();
        assertThat(query.count(ws, ofTool("GITHUB"), OpenWork.ALL)).isOne();
        assertThat(query.count(ws, ofTool("GITLAB"), OpenWork.ALL)).isZero();
        assertThat(query.destinations(ws, ALL, OpenWork.ALL))
                .containsExactly(new FeedbackDestinationCountDTO("GITHUB", 1));
    }

    private static FeedbackQueryFilter ofTool(String tool) {
        return new FeedbackQueryFilter(null, null, null, null, tool, null, null, null, null);
    }

    private static FeedbackQueryFilter filter(String slug) {
        return new FeedbackQueryFilter(null, null, null, slug, null, null, null, AT, AT.plusSeconds(60));
    }

    @Test
    void shouldKeepVisibleFeedbackReadsBoundedAsThePageGrows() {
        var scenario = data.scenario();
        authenticate(scenario);
        long ws = scenario.workspace().getId();
        var request = PageRequest.ofSize(32);
        for (int i = 0; i < 2; i++) {
            var check = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT);
            data.commentAt(check, AT.plusSeconds(i));
        }
        var small = reads.measure(() -> query.list(ws, ALL, request, OpenWork.ALL));
        for (int i = 2; i < 8; i++) {
            var work = data.onOtherWork(scenario);
            var member =
                    new ReviewIntegrationData.Scenario(work.workspace(), data.member(ws), work.practice(), work.item());
            var check = data.operationalCheck(member, CheckOutcome.NOT_MET, AT);
            data.commentAt(check, AT.plusSeconds(i));
        }
        var larger = reads.measure(() -> query.list(ws, ALL, request, OpenWork.ALL));
        assertThat(small.value().getContent()).hasSize(2);
        assertThat(larger.value().getContent()).hasSize(8);
        assertThat(larger.cost().statements())
                .as("small=%s, larger=%s", small.cost(), larger.cost())
                .isEqualTo(small.cost().statements());
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    private void authenticate(ReviewIntegrationData.Scenario scenario) {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(scenario.account().getId()).toString(), new String[0], "feedback-reader-token"));
    }
}
