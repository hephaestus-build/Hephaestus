package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** A point counts as told only if the text is about it, against the reference cases of the session runtime. */
class AboutTextTest extends BaseUnitTest {
    private static final String MAYA = "7";

    private final List<Problem> problems = new ArrayList<>(List.of(
            problem(1, List.of(new Where("src/export.ts", 11, 15)), List.of("nightly")),
            problem(2, List.of(new Where("src/csv.ts", 5, null)), List.of("toCsv", "km")),
            problem(3, List.of(new Where("src/csv.ts", 40, 42)), List.of()),
            problem(4, List.of(new Where("src/csv.ts", null, null)), List.of())));

    @Test
    void shouldTellAPointByANameOfItsOwn() {
        assertThat(tells("What does `nightly()` do if the upload fails?", null, Map.of(), 1))
                .isTrue();
        assertThat(tells("What does `nightly()` do if the upload fails?", null, Map.of(), 2))
                .isFalse();
        assertThat(tells("What does `nightly()` do?", null, Map.of(), 1, 2)).isFalse();
        assertThat(tells("What do `nightly()` and the `km` column do?", null, Map.of(), 1, 2))
                .isTrue();
    }

    @Test
    void shouldNotTakeAPartOfAWordForTheName() {
        assertThat(tells("It took 12kmh and 12km.", null, Map.of(), 2)).isFalse();
    }

    @Test
    void shouldTellAPointByThePlaceOfTheCommentOrItsLineInTheText() {
        assertThat(tells("What if it fails?", new Where("src/export.ts", 13, null), Map.of(), 1))
                .isTrue();
        assertThat(tells("What if it fails?", new Where("src/csv.ts", 6, null), Map.of(), 2))
                .isFalse();
        assertThat(tells("In src/csv.ts line 40, what if it fails?", null, Map.of(), 3))
                .isTrue();
        assertThat(tells("In src/export.ts line 15, what if it fails?", null, Map.of(), 1))
                .isTrue();
        assertThat(tells("In src/csv.ts line 13, what if it fails?", null, Map.of(), 1))
                .isFalse();
        assertThat(tells("In src/csv.ts line 39, what if it fails?", null, Map.of(), 3))
                .isFalse();
        assertThat(tells("In src/csv.ts line 42, what if it fails?", null, Map.of(), 3))
                .isTrue();
    }

    @Test
    void shouldNotTellAPointByAFileNameThatOtherProblemsShare() {
        assertThat(tells("Look at csv.ts again.", null, Map.of(), 3)).isFalse();
    }

    @Test
    void shouldTakeTheSendersWordsOnlyWhereTheProblemHasNothingOfItsOwn() {
        assertThat(tells("The file has no tests.", null, Map.of(), 4)).isFalse();
        assertThat(tells("The file has no tests.", null, Map.of(key(4), "has no tests"), 4))
                .isTrue();
        assertThat(tells("The file has no tests.", null, Map.of(key(4), "no header"), 4))
                .isFalse();
        assertThat(tells("The file has no tests.", null, Map.of(key(4), " "), 4))
                .isFalse();
        // Words of the sender do not help where the problem itself can show it.
        assertThat(tells("What if the upload fails?", null, Map.of(key(2), "upload"), 2))
                .isFalse();
    }

    @Test
    void shouldAskWordsOfItsOwnForEachOfTwoProblemsOnOneLine() {
        problems.add(problem(5, List.of(new Where("src/late.ts", 7, null)), List.of()));
        problems.add(problem(6, List.of(new Where("src/late.ts", 7, null)), List.of()));
        Where anchor = new Where("src/late.ts", 7, null);
        String text = "It has no limit and no name.";

        assertThat(tells(text, anchor, Map.of(), 5, 6)).isFalse();
        assertThat(tells(text, anchor, words("no limit", "no limit"), 5, 6)).isFalse();
        assertThat(tells(text, anchor, words("no limit", "no name"), 5, 6)).isTrue();
    }

    @Test
    void shouldNotCountWhatARepairedProblemShares() {
        problems.set(
                1,
                new Problem(
                        id(2),
                        Problem.State.REPAIRED,
                        2,
                        "B",
                        false,
                        false,
                        problems.get(1).where(),
                        List.of()));

        assertThat(tells("Look at csv.ts again.", null, Map.of(), 3)).isFalse();
        problems.set(
                3,
                new Problem(
                        id(4),
                        Problem.State.WITHDRAWN,
                        2,
                        "A",
                        false,
                        false,
                        problems.get(3).where(),
                        List.of()));
        assertThat(tells("Look at csv.ts again.", null, Map.of(), 3)).isTrue();
    }

    @Test
    void shouldReadThePlaceAndTheNamesOfAFindingFromItsStatementAndItsQuotes() {
        assertThat(AboutText.placeOf(
                        "exportTrips (src/export.ts line 13) hides it, so `nightly` and retry() go on.", List.of()))
                .isEqualTo(new AboutText.Found(
                        List.of(new Where("src/export.ts", 13, null)), List.of("nightly", "retry", "exportTrips")));
        List<Where> line = List.of(new Where("src/csv.ts", 5, null));
        assertThat(AboutText.placeOf("The change in src/csv.ts has no test.", line))
                .isEqualTo(new AboutText.Found(line, List.of()));
        List<Where> lines = List.of(new Where("src/csv.ts", 5, 7));
        assertThat(AboutText.placeOf("src/csv.ts line 6 has no test.", lines))
                .isEqualTo(new AboutText.Found(lines, List.of()));
        // Plain words are no names: every text could have them.
        assertThat(AboutText.placeOf("The description gives no reason, e.g. for 02:00 and/or later.", List.of()))
                .isEqualTo(new AboutText.Found(List.of(), List.of()));
    }

    private boolean tells(String text, @Nullable Where anchor, Map<EntryKey, String> words, int... numbers) {
        var send = new ItemSends.Send(
                "w1",
                "shared:1",
                Intent.Kind.TELL,
                List.of(),
                List.of(),
                0,
                anchor == null ? text : "",
                anchor == null ? List.of() : List.of(new ItemSends.Note(text, anchor)),
                words,
                Set.of());
        for (int number : numbers) {
            Problem problem = problems.stream()
                    .filter(one -> one.id().equals(id(number)))
                    .findFirst()
                    .orElseThrow();
            if (AboutText.tells(problems, problem, key(number), send).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static Map<EntryKey, String> words(String five, String six) {
        Map<EntryKey, String> words = new LinkedHashMap<>();
        words.put(key(5), five);
        words.put(key(6), six);
        return words;
    }

    private static Problem problem(int number, List<Where> where, List<String> names) {
        return new Problem(id(number), Problem.State.OPEN, 1, "A", false, false, where, names);
    }

    private static EntryKey key(int number) {
        return new EntryKey(id(number), MAYA, Place.WORK);
    }

    private static UUID id(int number) {
        return new UUID(0, number);
    }
}
