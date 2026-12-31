package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread.ReviewThreadStates.Stored;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class ReviewThreadStatesTest extends BaseUnitTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void shouldSayWhetherAThreadIsResolvedOnlyWhenItsRowsAgree(
            String name, List<Stored> rows, Map<String, Boolean> resolved) {
        assertThat(ReviewThreadStates.resolved(rows)).isEqualTo(resolved);
    }

    static Stream<Arguments> rows() {
        var open = new Stored("a", false);
        var resolved = new Stored("a", true);
        var other = new Stored("b", true);
        return Stream.of(
                Arguments.of("no row", List.of(), Map.of()),
                Arguments.of("one row for each thread", List.of(open, other), Map.of("a", false, "b", true)),
                Arguments.of("two rows that agree", List.of(resolved, resolved), Map.of("a", true)),
                Arguments.of("resolved, then open", List.of(resolved, open, other), Map.of("b", true)),
                Arguments.of("open, then resolved", List.of(open, resolved, other), Map.of("b", true)),
                Arguments.of("a third row settles nothing", List.of(open, resolved, open), Map.of()));
    }

    @ParameterizedTest(name = "resolved={0}, sender={1}, resolver={2}")
    @CsvSource({
        "true,  1, 2, 1",
        "true,  1,  , 1",
        "true,   , 2, 2",
        "true,   ,  ,  ",
        "false, 1, 2, 1",
        "false, 1,  , 1",
        "false,  , 2,  ",
        "false,  ,  ,  ",
    })
    void shouldNameWhoChangedTheThread(
            boolean resolved, @Nullable Long sender, @Nullable Long resolver, @Nullable Long changedBy) {
        assertThat(ReviewThreadStates.changedBy(resolved, sender, resolver)).isEqualTo(changedBy);
    }
}
