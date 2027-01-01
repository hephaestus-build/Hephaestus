package de.tum.cit.aet.hephaestus.practices.version;

import static de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState.ANSWERED;
import static de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState.NOT_TRIED;
import static de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState.NO_ANSWER;
import static de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState.RUNNING;
import static de.tum.cit.aet.hephaestus.practices.version.PracticeChange.BESIDE_THE_CHECK;
import static de.tum.cit.aet.hephaestus.practices.version.PracticeChange.CHECK;
import static de.tum.cit.aet.hephaestus.practices.version.PracticeChange.NONE;
import static de.tum.cit.aet.hephaestus.practices.version.PracticeChange.REVIEWER;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Meaning;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Refusal;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class PublicationTest extends BaseUnitTest {
    private static final PracticeDefinition BEFORE = DefinitionTestFixtures.definition();
    private static final WorkflowPin PACKAGE = new WorkflowPin(7, "names-issue");

    @ParameterizedTest(name = "{0}")
    @MethodSource("changes")
    void shouldNameWhatAVersionChanges(
            String change,
            PracticeDefinition after,
            @Nullable WorkflowPin before,
            @Nullable WorkflowPin now,
            PracticeChange expected) {
        assertThat(PracticeChange.between(
                        new PracticeChange.Content(BEFORE, before), new PracticeChange.Content(after, now)))
                .isEqualTo(expected);
    }

    private static Stream<Arguments> changes() {
        var criteria = DefinitionTestFixtures.withCriteria(BEFORE, "Name the issue.");
        var commentAtPlace = DefinitionTestFixtures.withCommentAtPlace(BEFORE, false);
        var reviewer = DefinitionTestFixtures.reviewedBy(BEFORE, ReviewedByKind.NOBODY);
        return Stream.of(
                Arguments.of("nothing", BEFORE, null, null, NONE),
                Arguments.of("nothing, with a package", BEFORE, PACKAGE, PACKAGE, NONE),
                Arguments.of("the comment position", commentAtPlace, null, null, BESIDE_THE_CHECK),
                Arguments.of("the comment position with a package", commentAtPlace, PACKAGE, PACKAGE, BESIDE_THE_CHECK),
                Arguments.of("the reviewer", reviewer, null, null, REVIEWER),
                Arguments.of("the name", DefinitionTestFixtures.rename(BEFORE, "Another name"), null, null, CHECK),
                Arguments.of(
                        "the name with a package",
                        DefinitionTestFixtures.rename(BEFORE, "Another name"),
                        PACKAGE,
                        PACKAGE,
                        CHECK),
                Arguments.of("the criteria", criteria, null, null, CHECK),
                Arguments.of(
                        "the criteria and the reviewer",
                        DefinitionTestFixtures.reviewedBy(criteria, ReviewedByKind.NOBODY),
                        null,
                        null,
                        CHECK),
                Arguments.of("a first package", BEFORE, null, PACKAGE, CHECK),
                Arguments.of("the package is gone", BEFORE, PACKAGE, null, CHECK),
                Arguments.of("another package", BEFORE, PACKAGE, new WorkflowPin(8, "names-issue"), CHECK),
                Arguments.of("another practice of it", BEFORE, PACKAGE, new WorkflowPin(7, "verify"), CHECK));
    }

    @ParameterizedTest(name = "{0} {1} confirmed: {2}, {3} {4}")
    @MethodSource("requests")
    void shouldSayWhatMayBePublished(
            @Nullable PracticeChange change,
            PracticeTrialState tried,
            boolean confirmNotTested,
            @Nullable Expectation expectation,
            @Nullable String reason,
            @Nullable Refusal expected) {
        assertThat(Publication.refusal(new Publication.Request(change, tried, confirmNotTested, expectation, reason)))
                .isEqualTo(expected);
    }

    private static Stream<Arguments> requests() {
        var same = Expectation.SAME;
        var unfinished = List.of(NOT_TRIED, RUNNING, NO_ANSWER).stream()
                .flatMap(tried -> Stream.of(
                        Arguments.of(CHECK, tried, false, same, "A typo.", Refusal.NOT_TESTED),
                        Arguments.of(CHECK, tried, true, same, "A typo.", null)));
        return Stream.concat(
                unfinished,
                Stream.of(
                        Arguments.of(NONE, ANSWERED, false, same, "A typo.", Refusal.NOTHING_CHANGED),
                        Arguments.of(BESIDE_THE_CHECK, NOT_TRIED, false, null, null, null),
                        Arguments.of(REVIEWER, NOT_TRIED, false, null, null, null),
                        Arguments.of(CHECK, ANSWERED, false, same, "A typo.", null),
                        Arguments.of(CHECK, ANSWERED, false, Expectation.NEW, "Asks for a video.", null),
                        Arguments.of(CHECK, ANSWERED, true, same, "A typo.", null),
                        Arguments.of(CHECK, ANSWERED, false, null, "A typo.", Refusal.EXPECTATION_MISSING),
                        Arguments.of(CHECK, NOT_TRIED, true, null, null, Refusal.EXPECTATION_MISSING),
                        Arguments.of(CHECK, ANSWERED, false, same, null, Refusal.REASON_MISSING),
                        Arguments.of(CHECK, NOT_TRIED, true, Expectation.NEW, " ", Refusal.REASON_MISSING),
                        Arguments.of(CHECK, ANSWERED, false, same, "a".repeat(1000) + " ", null),
                        Arguments.of(CHECK, ANSWERED, false, same, "a".repeat(1001), Refusal.REASON_INVALID),
                        Arguments.of(CHECK, ANSWERED, false, same, "A\u0000typo.", Refusal.REASON_INVALID),
                        Arguments.of(null, ANSWERED, false, null, null, null),
                        Arguments.of(null, NOT_TRIED, false, null, null, Refusal.NOT_TESTED),
                        Arguments.of(null, NOT_TRIED, true, null, null, null)));
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
        "BESIDE_THE_CHECK, NOT_TRIED, NOT_NEEDED",
        "REVIEWER, ANSWERED, NOT_NEEDED",
        "CHECK, ANSWERED, TESTED",
        "CHECK, NO_ANSWER, NOT_TESTED",
        ", ANSWERED, TESTED",
        ", NOT_TRIED, NOT_TESTED"
    })
    void shouldSayWhatThePublicationKeepsAboutTheTest(
            @Nullable PracticeChange change, PracticeTrialState tried, TestState expected) {
        assertThat(Publication.testState(new Publication.Request(change, tried, true, null, null)))
                .isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("meanings")
    void shouldKeepTheMeaningOnlyForTheSameExpectation(
            @Nullable PracticeChange change, @Nullable Expectation expectation, Meaning expected) {
        assertThat(Publication.meaning(change, expectation)).isEqualTo(expected);
    }

    private static Stream<Arguments> meanings() {
        return Stream.of(
                Arguments.of(null, null, Meaning.NEW),
                Arguments.of(BESIDE_THE_CHECK, null, Meaning.KEPT),
                Arguments.of(REVIEWER, null, Meaning.BY_DIGEST),
                Arguments.of(CHECK, Expectation.SAME, Meaning.KEPT),
                Arguments.of(CHECK, Expectation.NEW, Meaning.NEW),
                Arguments.of(CHECK, null, Meaning.NEW));
    }
}
