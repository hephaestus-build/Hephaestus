package de.tum.cit.aet.hephaestus.connections.integrations.outline.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.GroupAccess;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.PersonAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import reactor.core.publisher.Mono;

/**
 * The lists of who can open a collection. A stored list replaces the one before it, so a list that Outline did not
 * complete, or that names something else, must fail and not look like a shorter list.
 */
class OutlineApiClientMembershipsTest extends BaseUnitTest {
    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String TOKEN = "ol_api_secret";

    private static final String PEOPLE = """
        {"data":{"users":[{"id":"ada","name":"Ada"}],"memberships":[
          {"id":"m1","userId":"ada","collectionId":"col","permission":"read_write"},
          {"id":"m2","userId":"bob","collectionId":"col","permission":"admin"}]}}
        """;

    private static final String NO_GROUPS = "{\"data\":{\"groups\":[],\"groupMemberships\":[]}}";

    /** A client that answers each method with {@code body.apply(method, callOfThatMethod)}, and the methods it was asked. */
    private static OutlineApiClient client(BiFunction<String, Integer, String> body, List<String> asked) {
        ExchangeFunction exchange = request -> {
            String method = request.url().getPath().substring("/api/".length());
            int call = (int) asked.stream().filter(method::equals).count();
            asked.add(method);
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body(body.apply(method, call))
                    .build());
        };
        return OutlineClientFixture.client(exchange, SERVER_URL);
    }

    private static OutlineApiClient client(String people, String groups) {
        return client((method, call) -> method.equals("collections.memberships") ? people : groups, new ArrayList<>());
    }

    @Test
    void shouldReadThePeopleAndTheGroupsOfACollection() {
        var access = client(PEOPLE, """
                {"data":{"groups":[{"id":"g1","name":"Writers"}],
                  "groupMemberships":[{"id":"gm1","groupId":"g1","collectionId":"col","permission":"read"}]}}
                """).collectionAccess(SERVER_URL, TOKEN, "col", Supplier::get);

        assertThat(access.people())
                .containsExactly(new PersonAccess("ada", "read_write"), new PersonAccess("bob", "admin"));
        assertThat(access.groups()).containsExactly(new GroupAccess("g1", "Writers", "read"));
    }

    @Test
    void shouldReadTheGroupsUnderTheNameThatOlderOutlineUses() {
        var access = client(PEOPLE, """
                {"data":{"groups":[{"id":"g1","name":"Writers"}],
                  "collectionGroupMemberships":[{"id":"gm1","groupId":"g1","collectionId":"col","permission":"read"}]}}
                """).collectionAccess(SERVER_URL, TOKEN, "col", Supplier::get);

        assertThat(access.groups()).containsExactly(new GroupAccess("g1", "Writers", "read"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Of another collection.
                "{\"data\":{\"memberships\":[{\"id\":\"m\",\"userId\":\"ada\",\"collectionId\":\"other\",\"permission\":\"read\"}]}}",
                // Without a person.
                "{\"data\":{\"memberships\":[{\"id\":\"m\",\"collectionId\":\"col\",\"permission\":\"read\"}]}}",
                // A permission that is no word of Outline.
                "{\"data\":{\"memberships\":[{\"id\":\"m\",\"userId\":\"ada\",\"permission\":\"Read all\"}]}}",
                // The same row twice.
                "{\"data\":{\"memberships\":[{\"id\":\"m\",\"userId\":\"ada\",\"permission\":\"read\"},"
                        + "{\"id\":\"m\",\"userId\":\"ada\",\"permission\":\"read\"}]}}",
                // No list at all.
                "{\"data\":{\"users\":[]}}",
                "{}"
            })
    void shouldFailForAListOfPeopleThatItCannotTrust(String people) {
        var client = client(people, NO_GROUPS);

        assertThatThrownBy(() -> client.collectionAccess(SERVER_URL, TOKEN, "col", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldFailForAGroupThatOutlineDoesNotName() {
        var client = client(PEOPLE, """
                {"data":{"groups":[],"groupMemberships":[{"id":"gm1","groupId":"g1","permission":"read"}]}}
                """);

        assertThatThrownBy(() -> client.collectionAccess(SERVER_URL, TOKEN, "col", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }

    private static String members(int from, int to) {
        return "{\"data\":{\"groupMemberships\":["
                + IntStream.range(from, to)
                        .mapToObj(i -> "{\"id\":\"gm" + i + "\",\"userId\":\"user-" + i + "\",\"groupId\":\"g1\"}")
                        .collect(Collectors.joining(","))
                + "]}}";
    }

    @Test
    void shouldReadTheMembersOfAGroupOverPagesThatOverlapByOne() {
        var asked = new ArrayList<String>();
        var client = client((method, call) -> call == 0 ? members(0, 100) : members(99, 120), asked);

        assertThat(client.groupMembers(SERVER_URL, TOKEN, "g1", Supplier::get))
                .hasSize(120)
                .startsWith("user-0")
                .endsWith("user-119");
        assertThat(asked).containsExactly("groups.memberships", "groups.memberships");
    }

    @Test
    void shouldFailWhenAMemberMovedBetweenTwoPages() {
        var client = client((method, call) -> call == 0 ? members(0, 100) : members(100, 120), new ArrayList<>());

        assertThatThrownBy(() -> client.groupMembers(SERVER_URL, TOKEN, "g1", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldFailForAMemberOfAnotherGroup() {
        var client = client(
                (method, call) ->
                        "{\"data\":{\"groupMemberships\":[{\"id\":\"x\",\"userId\":\"ada\",\"groupId\":\"g2\"}]}}",
                new ArrayList<>());

        assertThatThrownBy(() -> client.groupMembers(SERVER_URL, TOKEN, "g1", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }
}
