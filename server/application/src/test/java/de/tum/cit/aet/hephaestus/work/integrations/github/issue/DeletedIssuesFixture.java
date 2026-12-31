package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.work.integrations.github.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.integrations.github.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** One repository with the stored issue and pull request {@link #NUMBER}, which the lists of its tool do not have. */
public final class DeletedIssuesFixture {
    public static final int NUMBER = 2;
    public static final long NATIVE_ID = 4001L;
    public static final String NAME = "acme/widgets";
    /** Of the missing issue, and of the missing pull request. */
    public static final long ITEM_NATIVE_ID = 5L;

    public static final long AUTHOR_NATIVE_ID = 9L;
    private static final long REPOSITORY = 7L;
    private static final long ISSUE = 20L;
    private static final String TYPE = "Issue";
    private static final long PULL_REQUEST = 30L;

    private final IssueRepository issues = mock(IssueRepository.class);
    private final DeletedItems deletedItems = mock(DeletedItems.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Issue issue = new Issue();
    private final PullRequest pullRequest = new PullRequest();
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

    public DeletedIssuesFixture() {
        issue.setId(ISSUE);
        issue.setNumber(NUMBER);
        lenient()
                .when(issues.findIssuesToProve(REPOSITORY))
                .thenReturn(List.of(
                        new StoredIssue(ISSUE - 1, ITEM_NATIVE_ID - 1, NUMBER - 1, AUTHOR_NATIVE_ID, TYPE, null),
                        stored(ISSUE, AUTHOR_NATIVE_ID, TYPE)));
        lenient().when(issues.findAllById(List.of(ISSUE))).thenReturn(List.of(issue));
        pullRequest.setId(PULL_REQUEST);
        pullRequest.setNumber(NUMBER);
        lenient()
                .when(issues.findPullRequestsToProve(REPOSITORY))
                .thenReturn(List.of(stored(PULL_REQUEST, AUTHOR_NATIVE_ID, null)));
        lenient().when(issues.findAllById(List.of(PULL_REQUEST))).thenReturn(List.of(pullRequest));
    }

    /** Both missing items have this author, and the missing issue has this type. */
    public void missing(@Nullable Long author, @Nullable String type) {
        lenient().when(issues.findIssuesToProve(REPOSITORY)).thenReturn(List.of(stored(ISSUE, author, type)));
        lenient()
                .when(issues.findPullRequestsToProve(REPOSITORY))
                .thenReturn(List.of(stored(PULL_REQUEST, author, null)));
    }

    /** Hephaestus last stored both missing items then. */
    public void writtenAt(Instant writtenAt) {
        lenient()
                .when(issues.findIssuesToProve(REPOSITORY))
                .thenReturn(List.of(new StoredIssue(ISSUE, ITEM_NATIVE_ID, NUMBER, AUTHOR_NATIVE_ID, TYPE, writtenAt)));
        lenient()
                .when(issues.findPullRequestsToProve(REPOSITORY))
                .thenReturn(List.of(
                        new StoredIssue(PULL_REQUEST, ITEM_NATIVE_ID, NUMBER, AUTHOR_NATIVE_ID, null, writtenAt)));
    }

    private static StoredIssue stored(long id, @Nullable Long author, @Nullable String type) {
        return new StoredIssue(id, ITEM_NATIVE_ID, NUMBER, author, type, null);
    }

    /** The issues that a tool said were deleted. */
    public static ProvenDeletions found(boolean complete, Integer... numbers) {
        return new ProvenDeletions(
                Arrays.stream(numbers)
                        .map(number ->
                                new StoredIssue(100L + number, 200L + number, number, AUTHOR_NATIVE_ID, TYPE, null))
                        .toList(),
                complete);
    }

    /** The stored issue or pull request, as a tool said that it was deleted. */
    public static ProvenDeletions found(Issue stored) {
        return new ProvenDeletions(
                List.of(new StoredIssue(stored.getId(), stored.getNativeId(), stored.getNumber(), null, null, null)),
                true);
    }

    public DeletedIssues deletedIssues() {
        return new DeletedIssues(issues, deletedItems, events);
    }

    public Repository repository() {
        var repository = new Repository();
        repository.setId(REPOSITORY);
        repository.setNativeId(NATIVE_ID);
        repository.setNameWithOwner(NAME);
        return repository;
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

    public void verifyErased(boolean erased) {
        verifyRemembered(DeletedItemKind.ISSUE, erased);
        verify(issues, erased ? times(1) : never()).delete(issue);
        verify(events, erased ? times(1) : never()).publishEvent(any(ScmDomainEvent.IssueDeleted.class));
        verify(issues, never()).delete(pullRequest);
    }

    public void verifyPullRequestErased(boolean erased) {
        verifyRemembered(DeletedItemKind.MERGE_REQUEST, erased);
        verify(issues, erased ? times(1) : never()).delete(pullRequest);
        verify(events, erased ? times(1) : never()).publishEvent(any(ScmDomainEvent.PullRequestDeleted.class));
        verify(issues, never()).delete(issue);
    }

    private void verifyRemembered(DeletedItemKind kind, boolean erased) {
        verify(deletedItems, erased ? times(1) : never()).add(REPOSITORY, kind, List.of(ITEM_NATIVE_ID));
    }
}
