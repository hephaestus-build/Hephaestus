package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;

/**
 * Hephaestus compares no people by their results (ADR 0202 rule 3). A {@code …Sort} enum of results has only orders of
 * time or urgency, and no response record has a person and a count beside it. Counts of work are not results: ADR 0205
 * has their rule.
 *
 * <p>The test cannot see an order in a query, a count inside a map, or a total that the web app computes.
 */
class ResultsCompareNobodyTest extends HephaestusArchitectureTest {

    private static final List<String> RESULT_MODULES = Stream.of("reviews", "mentoring", "evaluation", "learning")
            .map(module -> BASE_PACKAGE + "." + module + ".")
            .toList();

    /** By time, or the most urgent work first. Neither puts people in an order. */
    private static final Set<String> ORDERS = Set.of("NEWEST", "OLDEST", "ACTIONABILITY");

    private static final Pattern PERSON = Pattern.compile(
            "person|developer|author|recipient|member|login|account|reviewer|displayName", Pattern.CASE_INSENSITIVE);

    @Test
    void shouldSortResultsOnlyByTimeOrUrgency() {
        Map<String, Set<String>> orders = classes.stream()
                .filter(type -> ofResults(type.getName()))
                .filter(type -> type.isEnum() && type.getSimpleName().endsWith("Sort"))
                .map(JavaClass::reflect)
                .collect(Collectors.toMap(Class::getSimpleName, ResultsCompareNobodyTest::constants));

        assertThat(orders).as("the orders of the lists of results").isNotEmpty();
        assertThat(orders).allSatisfy((name, constants) -> assertThat(ORDERS).containsAll(constants));
    }

    @Test
    void shouldNotTotalResultsForAPerson() {
        Set<Class<?>> responses = StaffResponses.handlers(classes)
                .flatMap(handler -> StaffResponses.reach(ResolvableType.forMethodReturnType(handler)).stream())
                .filter(type -> ofResults(type.getName()))
                .collect(Collectors.toSet());

        assertThat(responses).as("the responses with results").isNotEmpty();
        assertThat(responses.stream()
                        .filter(ResultsCompareNobodyTest::totalsAPerson)
                        .map(Class::getSimpleName))
                .as("responses that total results for a person")
                .isEmpty();
    }

    record TotalOfAPersonFixture(String developerLogin, int notMet) {}

    record TotalOfAnAccountFixture(long accountId, int notMet) {}

    record TotalWithAPersonsIdFixture(long id, String displayName, int notMet) {}

    record OneResultFixture(UUID id, String developerLogin, int checkCount) {}

    enum PlantedSort {
        NEWEST,
        MOST_FINDINGS
    }

    @Test
    void shouldFindATotalForAPersonAndAnOrderByResults() {
        assertThat(totalsAPerson(TotalOfAPersonFixture.class)).isTrue();
        assertThat(totalsAPerson(TotalOfAnAccountFixture.class)).isTrue();
        assertThat(totalsAPerson(TotalWithAPersonsIdFixture.class)).isTrue();
        assertThat(totalsAPerson(OneResultFixture.class)).isFalse();
        assertThat(ORDERS.containsAll(constants(PlantedSort.class))).isFalse();
    }

    private static boolean ofResults(String name) {
        return RESULT_MODULES.stream().anyMatch(name::startsWith);
    }

    /** A result has a UUID, and its numbers describe that result. The id of a person is a number. */
    private static boolean totalsAPerson(Class<?> type) {
        if (!type.isRecord()) return false;
        RecordComponent[] parts = type.getRecordComponents();
        return Arrays.stream(parts).noneMatch(part -> part.getName().equals("id") && part.getType() == UUID.class)
                && Arrays.stream(parts).anyMatch(ResultsCompareNobodyTest::namesAPerson)
                && Arrays.stream(parts).anyMatch(ResultsCompareNobodyTest::isCount);
    }

    private static boolean namesAPerson(RecordComponent part) {
        return PERSON.matcher(part.getName()).find() && !isFlag(part.getType()) && (!isNumber(part) || isId(part));
    }

    private static boolean isCount(RecordComponent part) {
        return isNumber(part) && !isId(part);
    }

    private static boolean isId(RecordComponent part) {
        return part.getName().equals("id") || part.getName().endsWith("Id");
    }

    private static boolean isFlag(Class<?> type) {
        return type == boolean.class || type == Boolean.class;
    }

    private static boolean isNumber(RecordComponent part) {
        Class<?> type = part.getType();
        return Number.class.isAssignableFrom(type) || (type.isPrimitive() && !isFlag(type) && type != char.class);
    }

    private static Set<String> constants(Class<?> type) {
        return Arrays.stream(type.getEnumConstants())
                .map(Object::toString)
                .collect(Collectors.toCollection(TreeSet::new));
    }
}
