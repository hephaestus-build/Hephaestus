package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.dataformat.yaml.YAMLMapper;

class AnswerComparisonTest extends BaseUnitTest {

    private static final String SPECIFICATION = """
            openapi: 3.1.0
            paths:
              /things/{id}:
                get:
                  responses:
                    "200":
                      headers:
                        ETag: {required: true, schema: {type: string}}
                        X-Optional: {schema: {type: string}}
                      content:
                        application/json: {schema: {$ref: "#/components/schemas/Thing"}}
                    "204": {description: Nothing}
                    "4XX":
                      content:
                        application/problem+json: {schema: {$ref: "#/components/schemas/Problem"}}
              /things/catalog:
                get:
                  responses:
                    "200":
                      content:
                        application/json: {schema: {type: array, items: {type: string}}}
              /things/{id}/events:
                get:
                  responses:
                    "200":
                      content:
                        text/event-stream: {schema: {type: string}}
              /others:
                get:
                  responses:
                    "204": {description: Nothing}
            components:
              schemas:
                Problem:
                  type: object
                  required: [title]
                  properties:
                    title: {type: string}
                Thing:
                  type: object
                  required: [name]
                  properties:
                    name: {type: string}
                    note: {type: string}
                    size: {type: integer}
                    createdAt: {type: string, format: date-time}
                    state: {type: string, enum: [ON, OFF]}
                    kind: {type: string, examples: [SMALL, LARGE]}
                    labels: {type: object, additionalProperties: {type: string}}
                    parts: {type: array, items: {$ref: "#/components/schemas/Part"}}
                    shape: {$ref: "#/components/schemas/TaggedShape"}
                TaggedShape:
                  required: [type]
                  properties:
                    type: {type: string}
                  oneOf:
                  - $ref: "#/components/schemas/Circle"
                  - $ref: "#/components/schemas/Square"
                  discriminator:
                    propertyName: type
                    mapping:
                      circle: "#/components/schemas/Circle"
                      square: "#/components/schemas/Square"
                Part:
                  type: object
                  properties:
                    weight: {type: number}
                Shape:
                  type: object
                  required: [type]
                  properties:
                    type: {type: string}
                Circle:
                  allOf:
                  - $ref: "#/components/schemas/Shape"
                  - type: object
                    required: [radius]
                    properties:
                      radius: {type: integer}
                Square:
                  allOf:
                  - $ref: "#/components/schemas/Shape"
                  - type: object
                    required: [side]
                    properties:
                      side: {type: integer}
            """;

    private static final AnswerComparison COMPARISON =
            new AnswerComparison(new YAMLMapper().readTree(SPECIFICATION), List.of("/things/**"));

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    {"name": "a"}
                    {"name": "a", "kind": "A_LATER_VALUE", "labels": {"any": "label"}, "parts": [{"weight": 1.5}]}
                    {"name": "a", "state": "ON", "createdAt": "2026-12-22T08:00:00Z", "shape": {"type": "circle", "radius": 1}}
                    """)
    void shouldHandTheBodyToTheTestWhenTheAnswerMatches(String body) {
        assertThat(get("/things/1", thing(body))).isEqualTo(body);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    {}                                                       | body: required property 'name' not found
                    {"name": "a", "extra": 1}                                | body: property 'extra' is not defined
                    {"name": "a", "parts": [{"weight": 1, "extra": 1}]}      | body/parts/0: property 'extra' is not defined
                    {"name": 1}                                              | body/name: integer found, string expected
                    {"name": "a", "note": null}                              | body/note: null found, string expected
                    {"name": "a", "state": "BROKEN"}                         | body/state: does not have a value in the enumeration
                    {"name": "a", "createdAt": "yesterday"}                  | body/createdAt: does not match the date-time pattern
                    {"name": "a", "labels": {"any": 1}}                      | body/labels/any: integer found, string expected
                    {"name": "a", "shape": {"type": "circle", "side": 1}}    | body/shape: required property 'radius' not found
                    {"name": "a", "shape": {"type": "oval", "side": 1}}      | body/shape/type: does not have a value in the enumeration
                    {"name": "a", "shape": {"type": "circle", "radius": 1, "extra": 1}} | body/shape: property 'extra' is not evaluated
                    not JSON                                                 | the body is not JSON
                    """)
    void shouldNameTheFieldWhenTheBodyDiffers(String body, String difference) {
        assertDifference("/things/1", thing(body), "GET /things/{id} answered 200", difference);
    }

    @Test
    void shouldNotTakeARangeForADeclarationWhenAnErrorIsNotDeclared() {
        ClientResponse.Builder problem = answer(HttpStatus.CONFLICT, "application/problem+json", "{\"detail\": \"a\"}");

        assertDifference(
                "/things/1",
                problem,
                "GET /things/{id} answered 409",
                "status 409 is not declared, only 4XX",
                "body: required property 'title' not found",
                "body: property 'detail' is not defined");
    }

    @Test
    void shouldNameTheStatusWhenNoRangeCoversIt() {
        assertDifference("/things/1", ClientResponse.create(HttpStatus.FOUND), "status 302 is not declared");
    }

    @Test
    void shouldNameTheContentTypeWhenItDiffers() {
        assertDifference(
                "/things/1",
                answer(HttpStatus.OK, "text/plain", "a").header(HttpHeaders.ETAG, "1"),
                "the content type is text/plain, declared is application/json");
        assertDifference(
                "/things/1",
                ClientResponse.create(HttpStatus.OK).header(HttpHeaders.ETAG, "1"),
                "the content type is absent, declared is application/json");
        assertDifference(
                "/things/1",
                answer(HttpStatus.NO_CONTENT, "text/plain", "a"),
                "the content type is text/plain, declared is no body");
    }

    @Test
    void shouldNameTheHeaderWhenARequiredOneIsMissing() {
        assertDifference(
                "/things/1",
                answer(HttpStatus.OK, "application/json", "{\"name\": \"a\"}"),
                "the required header ETag is missing");
    }

    @Test
    void shouldCompareWithTheLiteralPathWhenATemplateMatchesToo() {
        assertThat(get("/things/catalog", answer(HttpStatus.OK, "application/json", "[\"a\"]")))
                .isEqualTo("[\"a\"]");
    }

    @Test
    void shouldAcceptOnlyARefusalWhenTheSpecificationHasNoSuchOperation() {
        assertThat(get("/things/1/unknown", ClientResponse.create(HttpStatus.NOT_FOUND)))
                .isEmpty();
        assertDifference(
                "/things/1/unknown",
                ClientResponse.create(HttpStatus.OK),
                "GET /things/1/unknown answered 200",
                "no such operation");
    }

    @Test
    void shouldCompareNothingWhenTheAreaIsNotNamed() {
        assertThat(get("/others", answer(HttpStatus.CONFLICT, "text/plain", "a")))
                .isEqualTo("a");
    }

    @Test
    void shouldNotWaitForTheBodyWhenTheAnswerIsAnEventStream() {
        ClientResponse.Builder stream = ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE)
                .body(Flux.concat(Flux.just(buffer("data: first\n\n")), Flux.never()));

        assertThat(client(stream)
                        .get()
                        .uri("/things/1/events")
                        .retrieve()
                        .bodyToFlux(String.class)
                        .blockFirst(Duration.ofSeconds(5)))
                .isEqualTo("first");
    }

    private static ClientResponse.Builder thing(String body) {
        return answer(HttpStatus.OK, "application/json", body).header(HttpHeaders.ETAG, "1");
    }

    private static ClientResponse.Builder answer(HttpStatus status, String type, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, type)
                .body(Flux.just(buffer(body)));
    }

    private static DataBuffer buffer(String text) {
        return DefaultDataBufferFactory.sharedInstance.wrap(text.getBytes(StandardCharsets.UTF_8));
    }

    private static WebClient client(ClientResponse.Builder answer) {
        return WebClient.builder()
                .baseUrl("http://localhost/api")
                .filter(COMPARISON)
                .exchangeFunction(request -> Mono.just(answer.build()))
                .build();
    }

    private static String get(String path, ClientResponse.Builder answer) {
        return Objects.requireNonNull(client(answer)
                .get()
                .uri(path)
                .exchangeToMono(response -> response.bodyToMono(String.class).defaultIfEmpty(""))
                .block(Duration.ofSeconds(5)));
    }

    private static void assertDifference(String path, ClientResponse.Builder answer, String... parts) {
        assertThatThrownBy(() -> get(path, answer))
                .hasCauseInstanceOf(AssertionError.class)
                .hasMessageContainingAll(parts);
    }
}
