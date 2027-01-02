package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentUsers;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class OutlineDocumentUsersTest extends BaseUnitTest {
    private static final String SERVER = "https://wiki.example.com";
    private static final Access GRANT = OutlineClientFixture.access(
            42, "team", SERVER, new ConnectionFencingToken(71, IntegrationKind.OUTLINE, 2, 3));
    private final List<String> calls = new ArrayList<>();

    private static String page(String data, int total) {
        return """
            {"pagination":{"offset":0,"limit":100,"total":%d},"data":%s}
            """.formatted(total, data);
    }

    private OutlineContent client(Map<String, String> responses) {
        var connections = mock(OutlineConnectionResolver.class);
        when(connections.keyOf(GRANT)).thenReturn(Optional.of(new BearerToken("fixture", null)));
        var http = OutlineClientFixture.client(
                request -> {
                    String method = request.url().getPath().substring("/api/".length());
                    calls.add(method);
                    var body = responses.get(method);
                    return Mono.just(
                            body == null
                                    ? ClientResponse.create(HttpStatus.NOT_FOUND)
                                            .build()
                                    : ClientResponse.create(HttpStatus.OK)
                                            .header("Content-Type", "application/json")
                                            .body(body)
                                            .build());
                },
                SERVER);
        return OutlineClientFixture.content(connections, http);
    }

    @Test
    void acceptsDirectAndGroupSharesButRejectsAnUnexplainedTeamMember() {
        var responses = new HashMap<String, String>();
        responses.put("documents.memberships", page("""
            {"memberships":[{"id":"m1","userId":"direct","documentId":"doc","permission":"read"}]}
            """, 1));
        responses.put("documents.group_memberships", page("""
            {"groups":[{"id":"g","name":"Writers"}],"groupMemberships":[{"id":"m2","documentId":"doc","groupId":"g","permission":"read"}]}
            """, 1));
        responses.put("groups.memberships", page("""
            {"groupMemberships":[{"id":"member-g","groupId":"g","userId":"member"}]}
            """, 1));
        var users = """
            {"id":"direct","role":"guest","isSuspended":false},
            {"id":"member","role":"member","isSuspended":false},
            {"id":"collection","role":"member","isSuspended":false}
            """;
        responses.put("documents.users", page("[" + users + "]", 3));
        var client = client(responses);
        var groups = new HashMap<String, Optional<List<String>>>();
        var members = Set.of("collection", "suspended");
        var listed = OutlineDocumentUsers.list(client, GRANT, Mode.JOB, "doc", null, null, members, groups);
        assertThat(listed.orElseThrow()).extracting(DocumentUser::id).containsExactly("direct", "member", "collection");
        responses.put("documents.users", page("[" + users + """
            ,{"id":"outsider","role":"admin","isSuspended":false}]
            """, 4));
        assertThat(OutlineDocumentUsers.list(client, GRANT, Mode.JOB, "doc", null, null, members, groups))
                .isEmpty();
        assertThat(calls.stream().filter("groups.memberships"::equals)).hasSize(1);
    }

    @Test
    void missingEndpointCannotFallBackToCollectionAccess() {
        var client = client(Map.of());
        assertThatThrownBy(() -> OutlineDocumentUsers.list(
                        client, GRANT, Mode.JOB, "doc", null, "read", Set.of("reader"), new HashMap<>()))
                .isInstanceOf(OutlineApiException.class);
        assertThat(calls).containsExactly("documents.users");
    }
}
