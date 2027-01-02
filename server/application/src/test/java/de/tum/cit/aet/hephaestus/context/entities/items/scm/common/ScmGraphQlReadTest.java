package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestResponses;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ScmGraphQlReadTest extends BaseUnitTest {
    private static final String DATA = "{\"repository\":null}";

    @Test
    void shouldNameNoRefusalWhenTheAnswerIsWhole() {
        assertThat(refusal(DATA, "")).isNull();
    }

    @Test
    void shouldSayThatDataIsMissingWhenTheAnswerHoldsNeitherDataNorAnError() {
        assertThat(ScmGraphQlRead.refusal(GitHubGraphQlTestResponses.decode("{\"data\":null}")))
                .isEqualTo("no data");
    }

    @Test
    void shouldNameTheTypeAndThePathOfAnErrorOnceAndLeaveOutItsText() {
        String errors = IntStream.range(0, 3).mapToObj("""
                        {"type":"FORBIDDEN","message":"private detail",
                        "path":["repository","comments","nodes",%d,"author","email"]}"""::formatted).collect(Collectors.joining(","));

        assertThat(refusal(DATA, errors))
                .isEqualTo("GraphQL errors (3): FORBIDDEN at repository.comments.nodes.author.email");
    }

    /** The type and the path come from outside, so the log takes only what can be a type or a field name. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    a person                          | ["ok","a b"] | other type at ok.?
                    AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA | ["login1"]   | other type at ?
                    NOT_FOUND                         | []           | NOT_FOUND without a path
                    """)
    void shouldWriteOnlyNamesOfTheErrorThatCanBeNamesOfAField(String type, String path, String expected) {
        assertThat(refusal(DATA, "{\"type\":\"%s\",\"message\":\"text\",\"path\":%s}".formatted(type, path)))
                .isEqualTo("GraphQL errors (1): " + expected);
    }

    @Test
    void shouldNameAFewErrorsWhenTheAnswerHoldsMany() {
        String errors = IntStream.range(0, 9)
                .mapToObj(index -> "{\"type\":\"FORBIDDEN\",\"message\":\"text\",\"path\":[\"%s\"]}"
                        .formatted("a".repeat(index + 1)))
                .collect(Collectors.joining(","));

        assertThat(refusal(DATA, errors))
                .startsWith("GraphQL errors (9): FORBIDDEN at a; FORBIDDEN at aa; ")
                .endsWith("FORBIDDEN at aaaaa");
    }

    private static @Nullable String refusal(String data, String errors) {
        return ScmGraphQlRead.refusal(
                GitHubGraphQlTestResponses.decode("{\"data\":%s,\"errors\":[%s]}".formatted(data, errors)));
    }
}
