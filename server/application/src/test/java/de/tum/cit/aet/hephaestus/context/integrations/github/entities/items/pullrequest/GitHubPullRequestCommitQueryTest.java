package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import graphql.ExecutionInput;
import graphql.GraphQLError;
import graphql.ParseAndValidate;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.UnExecutableSchemaGenerator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** The request is built at runtime, so no check of the stored documents sees a wrong field name in it. */
class GitHubPullRequestCommitQueryTest extends BaseUnitTest {

    @Test
    void shouldAskOnlyForFieldsThatTheSchemaOfGitHubHas() throws IOException {
        Map<Integer, String> cursors = new LinkedHashMap<>();
        for (int number = 1; number <= GitHubPullRequestCommitSyncService.PULL_REQUESTS_PER_CALL; number++)
            cursors.put(number, number % 2 == 0 ? "" : "Y3Vyc29yOjEwMA==");
        String query = GitHubPullRequestCommitSyncService.query(cursors);
        var schema = UnExecutableSchemaGenerator.makeUnExecutableSchema(new SchemaParser()
                .parse(new ClassPathResource("graphql/github/schema.github.graphql")
                        .getContentAsString(StandardCharsets.UTF_8)));

        var result = ParseAndValidate.parseAndValidate(
                schema, ExecutionInput.newExecutionInput(query).build());

        assertThat(result.getErrors()).extracting(GraphQLError::getMessage).isEmpty();
        assertThat(query)
                .contains(
                        "pr1: pullRequest(number: 1) { headRefOid baseRefName commits(first: 100, after: \"Y3Vyc29yOjEwMA==\")")
                .contains("pr2: pullRequest(number: 2) { headRefOid baseRefName commits(first: 100)");
    }
}
