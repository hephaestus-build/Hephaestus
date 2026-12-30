package de.tum.cit.aet.hephaestus.work.integrations.github.sync;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.GitHubGraphQlTestMapper;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestConnection;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Proves the deletion sweep's listing documents decode into the model types the sweep asks for, using
 * the production Jackson configuration.
 *
 * The JSON comes from the committed document's node selection set and is decoded with
 * {@link GitHubGraphQlTestMapper} so the test covers the document and the runtime mapper together.
 */
class GitHubDeletionSweepDocumentDecodingTest extends BaseUnitTest {

    /** Captures the field names selected inside the first {@code nodes { ... }} block. */
    private static final Pattern NODES_BLOCK = Pattern.compile("nodes\\s*\\{([^}]*)\\}");

    /**
     * Sample values for every field these documents are allowed to select, keyed by GraphQL type name.
     * An unknown field fails the test rather than being silently skipped: a new selection must be
     * proven decodable here too, which is the whole point.
     */
    private static Object sampleValueFor(String graphQlTypeName, String fieldName) {
        return switch (fieldName) {
            case "__typename" -> graphQlTypeName;
            case "number" -> 42;
            // GitHub sends a BigInt as a string. This one is larger than an int.
            case "fullDatabaseId" -> "4294967297";
            default ->
                throw new IllegalStateException("Document selects field '" + fieldName
                        + "' that this test has no sample value for. Add one so the new selection is proven "
                        + "to decode, or drop the field from the document.");
        };
    }

    @Test
    void shouldDecodePullRequestNumbersDocumentSelectionIntoPullRequestConnection() {
        String json = responseJsonForDocument("GetRepositoryPullRequestNumbers", "PullRequest");

        GHPullRequestConnection connection =
                GitHubGraphQlTestMapper.create().readValue(json, GHPullRequestConnection.class);

        assertThat(connection.getNodes()).extracting("number").containsExactly(42);
        assertThat(connection.getNodes()).extracting("fullDatabaseId").containsExactly(new BigInteger("4294967297"));
    }

    @Test
    void shouldDecodeIssueNumbersDocumentSelectionIntoIssueConnection() {
        String json = responseJsonForDocument("GetRepositoryIssueNumbers", "Issue");

        GHIssueConnection connection = GitHubGraphQlTestMapper.create().readValue(json, GHIssueConnection.class);

        assertThat(connection.getNodes()).extracting("number").containsExactly(42);
        assertThat(connection.getNodes()).extracting("fullDatabaseId").containsExactly(new BigInteger("4294967297"));
    }

    @Test
    void shouldReconcileNodeCountWithTotalCountSoTheSweepCanAuthorizeDeletion() {
        // The sweep refuses to delete unless node count equals the server's totalCount, so a document
        // whose connection drops totalCount on decode would disarm the sweep just as thoroughly as a
        // decode failure — silently, and while reporting success.
        String json = responseJsonForDocument("GetRepositoryPullRequestNumbers", "PullRequest");

        GHPullRequestConnection connection =
                GitHubGraphQlTestMapper.create().readValue(json, GHPullRequestConnection.class);

        assertThat(connection.getTotalCount()).isEqualTo(connection.getNodes().size());
        assertThat(connection.getPageInfo().getHasNextPage()).isFalse();
    }

    /** Without the id, the sweep confirms no repository and never deletes anything. */
    @ParameterizedTest
    @ValueSource(strings = {"GetRepositoryIssueNumbers", "GetRepositoryPullRequestNumbers"})
    void shouldAskWhichRepositoryAnswers(String documentName) {
        assertThat(stripComments(readDocument(documentName)))
                .containsPattern("repository\\(owner: \\$owner, name: \\$name\\) \\{\\s+databaseId\\s");
    }

    /**
     * Builds the JSON GitHub would return for {@code documentName}'s node selection — one node, with
     * exactly the fields the committed document asks for and nothing else.
     */
    private static String responseJsonForDocument(String documentName, String graphQlTypeName) {
        Set<String> selectedFields = nodeSelectionOf(readDocument(documentName));
        assertThat(selectedFields)
                .as("document %s selects no node fields — the parser or the document changed shape", documentName)
                .isNotEmpty();

        Map<String, Object> node = new LinkedHashMap<>();
        for (String field : selectedFields) {
            node.put(field, sampleValueFor(graphQlTypeName, field));
        }

        Map<String, Object> connection = new LinkedHashMap<>();
        connection.put("totalCount", 1);
        connection.put("pageInfo", Map.of("hasNextPage", false, "endCursor", "Y3Vyc29yOnYyOpHOAA"));
        connection.put("nodes", List.of(node));

        return JsonMapper.builder().build().writeValueAsString(connection);
    }

    /** Extracts the flat field names inside the document's {@code nodes { ... }} selection. */
    private static Set<String> nodeSelectionOf(String document) {
        Matcher matcher = NODES_BLOCK.matcher(stripComments(document));
        assertThat(matcher.find()).as("document has no nodes { ... } selection").isTrue();

        Set<String> fields = new LinkedHashSet<>();
        for (String line : matcher.group(1).split("\\s+", -1)) {
            if (!line.isBlank()) {
                fields.add(line.trim());
            }
        }
        return fields;
    }

    /** Comment lines may mention node selections or field names in prose; they are not selections. */
    private static String stripComments(String document) {
        return document.lines().filter(line -> !line.strip().startsWith("#")).reduce("", (a, b) -> a + "\n" + b);
    }

    private static String readDocument(String documentName) {
        ClassPathResource resource = new ClassPathResource("graphql/github/operations/" + documentName + ".graphql");
        try (InputStream stream = resource.getInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read GraphQL document: " + documentName, e);
        }
    }
}
