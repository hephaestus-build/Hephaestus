package de.tum.cit.aet.hephaestus.reviews.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.model.CheckMark;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Checks;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class CheckMarkServiceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Autowired
    CheckMarkService service;

    @Autowired
    CheckRepository checks;

    @Autowired
    CheckMarkRepository marks;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private Checks holds;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void anIncorrectResultSaysNothingUntilItsMarkIsRemoved() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        assertThat(holding(check)).containsExactly(check.getId());
        var mark = service.create(
                check.getWorkspaceId(),
                check.getId(),
                CheckMarkKind.INCORRECT,
                scenarioAccountId,
                "Incorrect location");
        assertThat(holding(check)).isEmpty();
        var removed = service.remove(
                check.getWorkspaceId(), check.getId(), mark.getId(), scenarioAccountId, "The location is verified");
        assertThat(removed.getRemovedAt()).isNotNull();
        assertThat(holding(check)).containsExactly(check.getId());
    }

    private List<UUID> holding(ReviewCheck check) {
        return checks
                .findHolding(
                        check.getWorkspaceId(),
                        check.getItemId(),
                        check.getPracticeId(),
                        check.getAboutAccountId(),
                        check.getAboutRole())
                .stream()
                .map(ReviewCheck::getId)
                .toList();
    }

    @Test
    void shouldCountAMarkAndItsRemoval() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        double set = marked("set");
        double removed = marked("removed");
        var mark = service.create(
                check.getWorkspaceId(),
                check.getId(),
                CheckMarkKind.INCORRECT,
                scenarioAccountId,
                "Incorrect location");

        service.remove(
                check.getWorkspaceId(), check.getId(), mark.getId(), scenarioAccountId, "The location is verified");

        assertThat(marked("set")).isEqualTo(set + 1);
        assertThat(marked("removed")).isEqualTo(removed + 1);
    }

    private double marked(String change) {
        return meters.get(PracticeMetrics.CHECK_MARKED)
                .tags("kind", "incorrect", "change", change)
                .counter()
                .count();
    }

    @Test
    void repeatedRemovalKeepsTheFirstActorReasonAndTime() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var mark = service.create(
                check.getWorkspaceId(),
                check.getId(),
                CheckMarkKind.ACCEPTED,
                scenarioAccountId,
                "Intentional tradeoff");
        var first = service.remove(
                check.getWorkspaceId(), check.getId(), mark.getId(), scenarioAccountId, "Reconsidered");
        var firstStored = marks.findById(first.getId()).orElseThrow();
        var second = service.remove(
                check.getWorkspaceId(), check.getId(), mark.getId(), scenarioAccountId, "Second request");
        assertThat(second.getRemovedAt()).isEqualTo(firstStored.getRemovedAt());
        assertThat(second.getRemovalReason()).isEqualTo("Reconsidered");
        assertThat(second.getRemovedById()).isEqualTo(first.getRemovedById());
    }

    @Test
    void foreignResultCannotBeMarked() {
        var check = data.check(data.scenario(), CheckOutcome.MET, Instant.now());
        assertThatThrownBy(() -> service.create(
                        scenario.workspace().getId(),
                        check.getId(),
                        CheckMarkKind.INCORRECT,
                        scenarioAccountId,
                        "Wrong workspace"))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void activeDuplicateMarkIsAConflict() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        service.create(
                check.getWorkspaceId(), check.getId(), CheckMarkKind.ACCEPTED, scenarioAccountId, "Intentional");
        assertThatThrownBy(() -> service.create(
                        check.getWorkspaceId(), check.getId(), CheckMarkKind.ACCEPTED, scenarioAccountId, "Again"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(
                                ((ResponseStatusException) e).getStatusCode().value())
                        .isEqualTo(409));
    }

    @Test
    void shouldAnswerEachHoldForItsOwnTime() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var foreign = data.check(data.scenario(), CheckOutcome.NOT_MET, Instant.now());
        long ws = check.getWorkspaceId();
        assertThat(hold(check)).isEqualTo(new Checks.Held.Stands());

        var mark = markIncorrect(check);
        assertThat(hold(check)).isEqualTo(new Checks.Held.MarkedIncorrect());
        assertThat(hold(check)).isEqualTo(new Checks.Held.MarkedIncorrect());
        service.remove(ws, check.getId(), mark.getId(), scenarioAccountId, "The location is verified");
        assertThat(hold(check)).isEqualTo(new Checks.Held.Stands());

        data.check(scenario, CheckOutcome.MET, Instant.now());
        assertThat(hold(check)).isEqualTo(new Checks.Held.Lapsed(NoLongerHolds.NEWER_CHECK));

        var unknown = UUID.randomUUID();
        assertThat(transactions.<Map<UUID, Checks.Held>>execute(
                        status -> holds.hold(ws, List.of(foreign.getId(), unknown))))
                .isEqualTo(Map.of(foreign.getId(), new Checks.Held.Deleted(), unknown, new Checks.Held.Deleted()));
    }

    /** Whichever of the two is second waits, and the answer names each mark and each removal that is committed by then. */
    @Test
    void shouldOrderAHoldWithAMarkAndWithItsRemoval() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var holding = Tx.stopping(() -> hold(check), "markedIncorrect");

        var heldFirst = meetings.meet(holding, Tx.running(() -> markIncorrect(check)));
        assertThat(heldFirst.secondWaited()).isTrue();
        assertThat(heldFirst.first()).isEqualTo(new Checks.Held.Stands());

        var removedFirst = meetings.meet(
                Tx.stopping(() -> removeMark(check, heldFirst.second()), "update check_mark"),
                Tx.running(() -> hold(check)));
        assertThat(removedFirst.secondWaited()).isTrue();
        assertThat(removedFirst.second()).isEqualTo(new Checks.Held.Stands());

        var markedFirst = meetings.meet(
                Tx.stopping(() -> markIncorrect(check), "insert into check_mark"), Tx.running(() -> hold(check)));
        assertThat(markedFirst.secondWaited()).isTrue();
        assertThat(markedFirst.second()).isEqualTo(new Checks.Held.MarkedIncorrect());

        var heldBeforeRemoval = meetings.meet(holding, Tx.running(() -> removeMark(check, markedFirst.first())));
        assertThat(heldBeforeRemoval.secondWaited()).isTrue();
        assertThat(heldBeforeRemoval.first()).isEqualTo(new Checks.Held.MarkedIncorrect());
        assertThat(hold(check)).isEqualTo(new Checks.Held.Stands());
    }

    /** A migrated check that keeps its text stands. A marked one keeps its mark when its text is cleared. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNameTheFirstReasonOfAnEmptiedCheck(boolean recordedSources) {
        var check = migrated(recordedSources);
        assertThat(hold(check)).isEqualTo(new Checks.Held.Stands());

        var mark = markIncorrect(check);
        clearText(check);
        data.check(scenario, CheckOutcome.MET, Instant.now());

        assertThat(hold(check)).isEqualTo(new Checks.Held.MarkedIncorrect());
        removeMark(check, mark);
        assertThat(hold(check)).isEqualTo(new Checks.Held.Emptied());
    }

    @Test
    void shouldOrderAHoldWithTheClearingOfTheText() {
        var clearedFirst = migrated(true);
        var after = meetings.meet(
                Tx.stopping(() -> clearText(clearedFirst), "explanation=NULL,example_note=NULL"),
                Tx.running(() -> hold(clearedFirst)));
        assertThat(after.secondWaited()).isTrue();
        assertThat(after.second()).isEqualTo(new Checks.Held.Emptied());

        scenario = data.onOtherWork(scenario);
        var heldFirst = migrated(true);
        var before = meetings.meet(
                Tx.stopping(() -> hold(heldFirst), "markedIncorrect"), Tx.running(() -> clearText(heldFirst)));
        assertThat(before.secondWaited()).isTrue();
        assertThat(before.first()).isEqualTo(new Checks.Held.Stands());
        assertThat(hold(heldFirst)).isEqualTo(new Checks.Held.Emptied());
    }

    /** A check as the 1.0 upgrade left it. The upgrade could not record the source kinds of each one. */
    private ReviewCheck migrated(boolean recordedSources) {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review_check SET evidence_version=0,source_kinds=CASE WHEN ? THEN source_kinds END WHERE id=?",
                    recordedSources,
                    check.getId());
        });
        return check;
    }

    /** Clears the text as the erasure of another member of the workspace does. */
    private long clearText(ReviewCheck check) {
        var member = new PersonScope(data.member(check.getWorkspaceId()).getId(), List.of(), List.of());
        var texts = catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(store -> store.store().equals("migrated_check_text"))
                .findFirst()
                .orElseThrow();
        return Objects.requireNonNull(transactions.<Long>execute(status -> texts.erase(texts.select(member), member)));
    }

    private Checks.Held hold(ReviewCheck check) {
        var held = transactions.<Map<UUID, Checks.Held>>execute(
                status -> holds.hold(check.getWorkspaceId(), List.of(check.getId())));
        return Objects.requireNonNull(Objects.requireNonNull(held).get(check.getId()));
    }

    private CheckMark markIncorrect(ReviewCheck check) {
        return service.create(
                check.getWorkspaceId(),
                check.getId(),
                CheckMarkKind.INCORRECT,
                scenarioAccountId,
                "Incorrect location");
    }

    private CheckMark removeMark(ReviewCheck check, CheckMark mark) {
        return service.remove(
                check.getWorkspaceId(), check.getId(), mark.getId(), scenarioAccountId, "The location is verified");
    }
}
