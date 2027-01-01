package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** The answers of a tool about the item {@link #NUMBER}, which its lists do not have. */
public final class DeletedIssuesFixture {
    public static final int NUMBER = 2;
    public static final long NATIVE_ID = 4001L;
    public static final String NAME = "acme/widgets";
    /** Of the missing issue, and of the missing pull request. */
    public static final long ITEM_NATIVE_ID = 5L;

    public static final long AUTHOR_NATIVE_ID = 9L;

    private final Map<String, Deque<Answer>> answers = new HashMap<>();

    /** The last answer to a question repeats. */
    public record Answer(HttpStatus status, String body, Map<String, String> headers) {
        public static Answer of(int status) {
            return of(status, "{}");
        }

        public static Answer of(int status, String body) {
            return new Answer(HttpStatus.valueOf(status), body, Map.of());
        }

        public static Answer limited() {
            return new Answer(HttpStatus.TOO_MANY_REQUESTS, "{}", Map.of(HttpHeaders.RETRY_AFTER, "3600"));
        }
    }

    /** The issues that a tool said were deleted. */
    public static ProvenDeletions found(boolean complete, Integer... numbers) {
        return new ProvenDeletions(
                Arrays.stream(numbers)
                        .map(number ->
                                new StoredIssue(100L + number, 200L + number, number, AUTHOR_NATIVE_ID, "Issue", null))
                        .toList(),
                complete);
    }

    public void answer(String question, Answer... inOrder) {
        answers.put(question, new ArrayDeque<>(Arrays.asList(inOrder)));
    }

    public Mono<ClientResponse> answerTo(String question) {
        var left = Objects.requireNonNull(answers.get(question), question);
        var answer = left.size() == 1 ? left.element() : left.remove();
        return Mono.just(ClientResponse.create(answer.status())
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .headers(headers -> answer.headers().forEach(headers::set))
                .body(answer.body())
                .build());
    }
}
