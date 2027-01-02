package de.tum.cit.aet.hephaestus.mentoring.conversations.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The feedback on one piece of work with the practices that it names, from the rows and the answer of Practices. */
class DeliveredWorkFeedbackReadIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String URL = "https://example.test/item";

    @Autowired
    private ReviewIntegrationData data;

    private final List<DeliveredFeedback.OnWork> comments = new ArrayList<>();

    @Autowired
    private Practices practices;

    @Autowired
    private FeedbackPractices feedbackPractices;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private SqlReadMeasurement reads;

    private Scenario scenario;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
    }

    @Test
    void shouldKeepTheCheckedTitlesWhenATitleChangesAfterTheReview() {
        var second = practice("a-first-slug");
        var onScenario = data.check(scenario, CheckOutcome.NOT_MET, AT);
        var onSecond = data.check(with(second), CheckOutcome.NOT_MET, AT.plusSeconds(1));
        var piece = piece(0, onSecond);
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
                .containsExactly(new DeliveredFeedbackPracticeDTO("a-first-slug", "Checked title"));
        assertThat(read).allSatisfy(row -> assertThat(row.copies()).hasSize(1));
    }

    void shouldReadFiftyPiecesWithTheStatementsOfOne() {
        piece(0, data.check(scenario, CheckOutcome.NOT_MET, AT));
        var service = service();
        long workspaceId = scenario.workspace().getId();
        var one = reads.measure(() -> service.get(workspaceId, URL).feedback());
        // Each piece names another practice, so a statement for each practice shows too.
        for (int index = 1; index < 50; index++)
            piece(index, data.check(with(practice("practice-" + index)), CheckOutcome.NOT_MET, AT));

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
                PracticeKind.of(scenario.item().getKind()),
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

    // The address, the person and the evidence have their own tests. Here every check may be shown.
    private DeliveredWorkFeedbackService service() {
        var items = mock(ProductItemQuery.class);
        when(items.atUrl(scenario.workspace().getId(), URL))
                .thenReturn(Optional.of(new ItemRef(
                        scenario.workspace().getId(),
                        Objects.requireNonNull(scenario.item().getId()),
                        scenario.item().getKind(),
                        null)));
        var references = mock(ProductReferenceQuery.class);
        long id = Objects.requireNonNull(scenario.item().getId());
        var ref = new ItemRefDTO(Long.toString(id), "github.pull_request", null, null, ProviderReference.UNAVAILABLE);
        when(references.items(anyLong(), anyCollection())).thenReturn(Map.of(id, ref));
        var developer = mock(CurrentDeveloperLookup.class);
        when(developer.currentDeveloperId())
                .thenReturn(Optional.ofNullable(scenario.account().getId()));
        var ledger = mock(DeliveredFeedback.class);
        when(ledger.onWork(
                        scenario.workspace().getId(),
                        Objects.requireNonNull(scenario.account().getId()),
                        id))
                .thenAnswer(invocation -> List.copyOf(comments));
        return new DeliveredWorkFeedbackService(items, references, ledger, practices, developer);
    }

    private UUID piece(int index, ReviewCheck check) {
        var finding = UUID.randomUUID();
        var copy = new DeliveredWorkFeedbackCopyDTO(
                UUID.randomUUID(),
                FeedbackCopyKind.SUMMARY,
                "comment-" + index,
                null,
                null,
                null,
                null,
                null,
                AT.plusSeconds(index));
        comments.addFirst(
                new DeliveredFeedback.OnWork(finding, Objects.requireNonNull(check.getPracticeVersionId()), copy));
        return finding;
    }
}
