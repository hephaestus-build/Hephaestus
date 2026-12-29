package de.tum.cit.aet.hephaestus.mentor.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The feedback on one piece of work with the practices that it names, from the rows and the answer of Practices. */
class DeliveredWorkFeedbackReadIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String URL = "https://example.test/item";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private DeliveredWorkFeedbackRepository ledger;

    @Autowired
    private Practices practices;

    @Autowired
    private FeedbackPractices feedbackPractices;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private ResultFactsQuery results;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private Scenario scenario;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
    }

    @Test
    void shouldKeepTheCheckedTitlesInTheOrderOfTheSlugsWhenATitleChangesAfterTheReview() {
        // Its slug comes first and its ID comes last.
        var second = practice("a-first-slug");
        var onScenario = data.result(scenario, ResultOutcome.NOT_MET, AT);
        var onSecond = data.result(with(second), ResultOutcome.NOT_MET, AT.plusSeconds(1));
        var piece = piece(0, onScenario, onSecond);
        var newer = piece(1, onScenario);
        long checkedId = Objects.requireNonNull(second.getCurrentVersion().getId());
        var checkedIds = Set.of(checkedId);
        var before = feedbackPractices.feedbackContext(scenario.workspace().getId(), checkedIds);
        assertThat(before.values()).extracting(context -> context.name()).containsExactly("Checked title");
        versions.append(second, DefinitionTestFixtures.definition("Later title", "Later criteria."), null);

        var read = read();

        assertThat(feedbackPractices.feedbackContext(scenario.workspace().getId(), checkedIds))
                .isEqualTo(before);
        var checked = new DeliveredFeedbackPracticeDTO(scenario.practice().getSlug(), "Describe the change");
        assertThat(read).extracting(DeliveredWorkFeedbackItemDTO::id).containsExactly(newer, piece);
        assertThat(read.getFirst().practices()).containsExactly(checked);
        assertThat(read.getLast().practices())
                .containsExactly(new DeliveredFeedbackPracticeDTO("a-first-slug", "Checked title"), checked);
        assertThat(read).allSatisfy(row -> assertThat(row.copies()).hasSize(1));
    }

    @Test
    void shouldNameThePracticeByItsSlugWhenTheCheckedVersionHasNoName() {
        piece(0, data.result(scenario, ResultOutcome.NOT_MET, AT));
        // Authoring refuses a definition without a name, but older stored versions have none.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.sql("SET LOCAL session_replication_role = replica").update();
            assertThat(jdbc.sql("UPDATE practice_version SET definition = definition - 'name' WHERE id = :id")
                            .param("id", scenario.practice().getCurrentVersion().getId())
                            .update())
                    .isEqualTo(1);
        });

        var slug = scenario.practice().getSlug();
        assertThat(read())
                .singleElement()
                .satisfies(row ->
                        assertThat(row.practices()).containsExactly(new DeliveredFeedbackPracticeDTO(slug, slug)));
    }

    @Test
    void shouldReadFiftyPiecesWithTheStatementsOfOne() {
        piece(0, data.result(scenario, ResultOutcome.NOT_MET, AT));
        var service = service();
        long workspaceId = scenario.workspace().getId();
        var one = reads.measure(() -> service.get(workspaceId, URL).feedback());
        // Each piece names another practice, so a statement for each practice shows too.
        for (int index = 1; index < 50; index++)
            piece(index, data.result(with(practice("practice-" + index)), ResultOutcome.NOT_MET, AT));

        var fifty = reads.measure(() -> service.get(workspaceId, URL).feedback());

        assertThat(one.value()).hasSize(1);
        assertThat(fifty.value()).hasSize(50).allSatisfy(row -> {
            assertThat(row.practices()).hasSize(1);
            assertThat(row.copies()).hasSize(1);
        });
        assertThat(fifty.value())
                .flatExtracting(DeliveredWorkFeedbackItemDTO::practices)
                .doesNotHaveDuplicates();
        assertThat(fifty.cost().statements())
                .as("one=%s, fifty=%s", one.cost(), fifty.cost())
                .isEqualTo(one.cost().statements());
    }

    private Practice practice(String slug) {
        return versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                slug,
                scenario.item().getKind(),
                DefinitionTestFixtures.definition("Checked title", "Checked criteria."),
                null,
                0,
                null));
    }

    private Scenario with(Practice practice) {
        return new Scenario(scenario.workspace(), scenario.account(), practice, scenario.item());
    }

    private List<DeliveredWorkFeedbackItemDTO> read() {
        return service().get(scenario.workspace().getId(), URL).feedback();
    }

    // The address, the person and the evidence have their own tests. Here every result may be shown.
    private DeliveredWorkFeedbackService service() {
        var items = mock(ProductItemQuery.class);
        when(items.atUrl(scenario.workspace().getId(), URL))
                .thenReturn(Optional.of(new ItemRef(
                        scenario.workspace().getId(),
                        Objects.requireNonNull(scenario.item().getId()),
                        scenario.item().getKind(),
                        scenario.item().getSourceId(),
                        null,
                        null)));
        var references = mock(ProductReferenceQuery.class);
        when(references.items(anyLong(), anyCollection())).thenReturn(Map.of());
        var developer = mock(CurrentDeveloperLookup.class);
        when(developer.currentDeveloperId())
                .thenReturn(Optional.ofNullable(scenario.account().getId()));
        var policy = mock(ResultVisibilityPolicy.class);
        when(policy.permitsHistory(anyLong(), anyCollection(), any())).thenAnswer(invocation -> {
            Collection<ResultFacts> rows = invocation.getArgument(1);
            return rows.stream().map(ResultFacts::id).collect(Collectors.toSet());
        });
        return new DeliveredWorkFeedbackService(items, references, ledger, practices, developer, results, policy);
    }

    /** Delivered feedback on the work, with one posted copy, that rests on the results. */
    private UUID piece(int index, Result... basis) {
        var id = UUID.randomUUID();
        var at = Timestamp.from(AT.plusSeconds(100L + index));
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','DELIVERED','Recorded feedback.',:at,:at)
            """)
                .param("id", id)
                .param("ws", scenario.workspace().getId())
                .param("review", basis[0].getReviewId())
                .param("item", scenario.item().getId())
                .param("developer", scenario.account().getId())
                .param("at", at)
                .update();
        for (int ordinal = 0; ordinal < basis.length; ordinal++)
            jdbc.sql("""
                INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
                VALUES(:id,:ws,:feedback,:result,:developer,:ordinal)
                """)
                    .param("id", UUID.randomUUID())
                    .param("ws", scenario.workspace().getId())
                    .param("feedback", id)
                    .param("result", basis[ordinal].getId())
                    .param("developer", scenario.account().getId())
                    .param("ordinal", ordinal)
                    .update();
        var copy = UUID.randomUUID();
        jdbc.sql("""
            WITH added AS (
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,created_at)
                VALUES(:id,:ws,:feedback,'SUMMARY',0,:at)
                RETURNING id,workspace_id,feedback_id
            )
            INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,write_key,write_marker,external_ref,external_url,posted_at)
            SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT','POSTED',:at,:key,:marker,:ref,:url,:at FROM added
            """)
                .param("id", copy)
                .param("ws", scenario.workspace().getId())
                .param("feedback", id)
                .param("at", at)
                .param("key", copy.toString())
                .param("marker", FeedbackTestMarkers.copyMarker(copy))
                .param("ref", "comment-" + index)
                .param("url", "https://example.test/comment/" + index)
                .update();
        return id;
    }
}
