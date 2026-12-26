package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.FeedbackReadbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadRequest;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadback;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.ReplacedGitLabConnection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.Exceptions;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class GitLabFeedbackCopyReaderTest {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion -> inclusion
                    .withValueInclusion(JsonInclude.Include.NON_NULL)
                    .withContentInclusion(JsonInclude.Include.NON_NULL))
            .build();
    private static final UUID COPY = UUID.fromString("32000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_COPY = UUID.fromString("32000000-0000-4000-8000-000000000002");
    private static final String MARKER = "<!-- hephaestus-feedback-copy:" + COPY + " -->";
    private static final String HEAD = "b".repeat(40);
    private static final String SERVER = "https://gitlab.example.test";
    private static final FeedbackAnchor CITED = new FeedbackAnchor("src/actual.ts", 12, 14, CitationSide.NEW);
    // GitLab writes one time in two ways: its REST answer keeps the milliseconds, its GraphQL answer cuts them off.
    private static final String REST_TIME = "2026-01-01T00:00:00.749Z";
    private static final String GRAPHQL_TIME = "2026-01-01T00:00:00Z";

    @Test
    void shouldReadActualRenderingAndTheRestRangeOfTheSameObservedNote() {
        var actual = read(data(note()), rest());
        assertThat(actual.status()).isEqualTo(CopyReadback.Status.FOUND);
        assertThat(actual.body()).isEqualTo("Actual provider text\n" + MARKER);
        assertThat(actual.renderedBody()).isEqualTo("<p>Actual rendered text</p>");
        assertThat(actual.anchor()).isEqualTo(new FeedbackAnchor("src/actual.ts", 12, 14, CitationSide.NEW));
    }

    @Test
    void shouldNotReadThePositionsFromAnotherConnection() {
        var connection = new ReplacedGitLabConnection(1L);
        var graphQl = mock(GitLabCalls.Access.class);
        when(graphQl.graphQl(any())).thenReturn(FeedbackReadbackFixtures.client("gitlab", data(note())));
        var reader = new GitLabFeedbackCopyReader(
                ScmFeedbackFixtures.resolver(),
                GitLabCallsFixture.withGraphQlOf(
                        graphQl,
                        GitLabCallsFixture.over(
                                connection.credentials(),
                                () -> connection.recorded(
                                        WebClient.builder().exchangeFunction(request -> Mono.just(answer(rest())))))));

        assertThat(reader.read(target(false), List.of(request(COPY, 1, CITED))))
                .singleElement()
                .satisfies(copy -> assertThat(copy.status()).isEqualTo(CopyReadback.Status.UNAVAILABLE));
        assertThat(connection.requests()).isEmpty();
    }

    @Test
    void shouldConfirmANoteThatGitLabMovedToAnotherHeadButKeptItsPostedRange() {
        var actual = moved(note(), 12, 14);

        assertThat(actual.status()).isEqualTo(CopyReadback.Status.MOVED_BY_PROVIDER);
        assertThat(actual.outdated()).isTrue();
        assertThat(actual.anchor()).isEqualTo(CITED);
        assertThat(actual.allowsEdit()).isTrue();
        assertThat(moved(note().put("resolved", true), 12, 14).allowsEdit()).isFalse();
        assertThat(moved(note().put("body", "No marker"), 12, 14).status()).isEqualTo(CopyReadback.Status.NOT_OWNED);
    }

    @ParameterizedTest
    @CsvSource({"11,14", "12,16", "14,16"})
    void shouldRefuseAChangedRangeEvenWhenTheNewEndMatchesTheVisibleLine(int start, int end) {
        assertThat(moved(note(), start, end)).isEqualTo(CopyReadback.refused(COPY, CopyReadback.Status.UNAVAILABLE));
    }

    private static CopyReadback moved(ObjectNode note, int start, int end) {
        var rest = rest();
        String head = "c".repeat(40);
        ((ObjectNode) note.path("position")).put("newLine", 16);
        ((ObjectNode) note.path("position").path("diffRefs")).put("headSha", head);
        var position = (ObjectNode) rest.path("position");
        position.put("head_sha", head).put("new_line", 16);
        ((ObjectNode) position.path("line_range").path("start")).put("new_line", start);
        ((ObjectNode) position.path("line_range").path("end")).put("new_line", end);
        return read(data(note), rest);
    }

    @Test
    void shouldRefuseAnInconsistentRangeOnTheReviewedHead() {
        var note = note();
        var rest = rest();
        ((ObjectNode) note.path("position")).put("newLine", 16);
        ((ObjectNode) rest.path("position")).put("new_line", 16);
        assertThat(read(data(note), rest).status()).isEqualTo(CopyReadback.Status.UNAVAILABLE);
    }

    @Test
    void shouldRefusePositionFactsFromAnotherReadOfTheNote() {
        var changed = rest().put("updated_at", "2026-01-01T00:00:01.000Z");
        assertThat(read(data(note()), changed)).isEqualTo(CopyReadback.refused(COPY, CopyReadback.Status.UNAVAILABLE));
        changed = rest().put("body", "A concurrent edit");
        assertThat(read(data(note()), changed).status()).isEqualTo(CopyReadback.Status.UNAVAILABLE);
        changed = rest();
        ((ObjectNode) changed.path("position")).put("head_sha", "c".repeat(40));
        assertThat(read(data(note()), changed).status()).isEqualTo(CopyReadback.Status.UNAVAILABLE);
    }

    @Test
    void shouldRefuseANoteThatMovedWithTheSameTextInTheSameSecond() {
        var moved = rest();
        ((ObjectNode) moved.path("position")).put("new_line", 15);
        ((ObjectNode) moved.path("position").path("line_range").path("end")).put("new_line", 15);
        assertThat(read(data(note()), moved).status()).isEqualTo(CopyReadback.Status.UNAVAILABLE);
        moved = rest();
        ((ObjectNode) moved.path("position")).put("new_path", "src/other.ts");
        assertThat(read(data(note()), moved).status()).isEqualTo(CopyReadback.Status.UNAVAILABLE);
    }

    /** GitLab 19.5 answers a note on one unchanged line with both line numbers and no range. */
    @ParameterizedTest
    @CsvSource({"OLD,5", "NEW,6"})
    void shouldReadANoteOnAnUnchangedLineOnTheSideThatTheCopyCites(CitationSide side, int line) {
        var note = note();
        ((ObjectNode) note.path("position")).put("oldLine", 5).put("newLine", 6);
        var rest = rest();
        ((ObjectNode) rest.path("position"))
                .put("old_line", 5)
                .put("new_line", 6)
                .putNull("line_range");

        assertFoundAt(data(note), rest, new FeedbackAnchor("src/actual.ts", line, line, side));
    }

    /** GitLab 19.5 gives both ends of an unchanged range the type {@code old}, so the type does not name the side. */
    @ParameterizedTest
    @CsvSource({"OLD,6,7", "NEW,7,8"})
    void shouldReadANoteOnAnUnchangedRangeOnTheSideThatTheCopyCites(CitationSide side, int start, int end) {
        var note = note();
        ((ObjectNode) note.path("position")).put("oldLine", 7).put("newLine", 8);
        var rest = rest();
        var position = (ObjectNode) rest.path("position");
        position.put("old_line", 7).put("new_line", 8);
        var range = position.putObject("line_range");
        range.putObject("start").put("type", "old").put("old_line", 6).put("new_line", 7);
        range.putObject("end").put("type", "old").put("old_line", 7).put("new_line", 8);

        assertFoundAt(data(note), rest, new FeedbackAnchor("src/actual.ts", start, end, side));
    }

    @Test
    void shouldReadTheOtherCopiesOfAPackageWhenOneNoteIsUnreadable() {
        var unreadable = note();
        ((ObjectNode) unreadable.path("position")).put("newLine", 0);

        assertThat(readTwo(unreadable, request -> Mono.just(answer(rest()))))
                .containsExactly(
                        tuple(OTHER_COPY, CopyReadback.Status.UNAVAILABLE), tuple(COPY, CopyReadback.Status.FOUND));
    }

    @Test
    void shouldReadTheOtherCopiesOfAPackageWhenOneNoteIsGoneAtTheSecondRead() {
        assertThat(readTwo(
                        note(),
                        request -> Mono.just(
                                request.url().getPath().endsWith("/notes/2")
                                        ? ClientResponse.create(HttpStatus.NOT_FOUND)
                                                .build()
                                        : answer(rest()))))
                .containsExactly(
                        tuple(OTHER_COPY, CopyReadback.Status.UNAVAILABLE), tuple(COPY, CopyReadback.Status.FOUND));
    }

    /** The largest package has 31 copies, and a wait for each of its notes could outlast the lease of the send. */
    @Test
    void shouldReadTheLargestPackageUnderOneWaitInsideTheLeaseOfASend() {
        var waiting = new AtomicInteger();
        var most = new AtomicInteger();
        // GitLab answers only after every place is taken, so the test does not depend on how fast the reads start.
        var full = Sinks.empty();

        assertThat(readLargestPackage(request -> {
                    int now = waiting.incrementAndGet();
                    most.accumulateAndGet(now, Math::max);
                    if (now == GitLabFeedbackCopyReader.CONCURRENT_POSITION_READS) full.tryEmitEmpty();
                    return full.asMono().then(Mono.delay(Duration.ofMillis(50))).map(_ -> {
                        waiting.decrementAndGet();
                        return answer(rest());
                    });
                }))
                .hasSize(31)
                .containsOnly(CopyReadback.Status.FOUND);
        assertThat(most).hasValue(GitLabFeedbackCopyReader.CONCURRENT_POSITION_READS);
        // At most one wait for each page of notes, then one for all positions. The send's own writes need the rest.
        assertThat(GitLabMrResolver.GRAPHQL_TIMEOUT.multipliedBy(GitLabFeedbackCopyReader.MAX_PAGES + 1))
                .isLessThanOrEqualTo(ActionExecutor.LEASE.dividedBy(2));
    }

    @Test
    void shouldEndTheReadWhenGitLabItselfFails() {
        var requests = new AtomicInteger();

        assertThat(readLargestPackage(request -> {
                    requests.incrementAndGet();
                    return Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                            .build());
                }))
                .hasSize(31)
                .containsOnly(CopyReadback.Status.UNAVAILABLE);
        // Each read asks three times during an outage.
        assertThat(requests).hasValueLessThanOrEqualTo(GitLabFeedbackCopyReader.CONCURRENT_POSITION_READS * 3);
    }

    @Test
    void shouldPropagateALimitWhenReactorJoinsPositionReadFailures() {
        var limit = new ProviderReply.ThrottleException(Instant.parse("2026-01-01T01:00:00Z"));
        var joined = Exceptions.multiple(new IllegalStateException(), limit);
        var reader = reader(data(note()), request -> Mono.error(joined));

        assertThatThrownBy(() -> reader.read(target(false), List.of(request(COPY, 1, CITED))))
                .satisfies(failure -> assertThat(ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class))
                        .isSameAs(limit));
    }

    @Test
    void shouldTellTheCallerThatGitLabLimitsTheRead() {
        var requests = new AtomicInteger();

        assertThatThrownBy(() -> readLargestPackage(request -> {
                    requests.incrementAndGet();
                    return Mono.just(
                            ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS).build());
                }))
                .satisfies(limit -> assertThat(ProviderReply.causeOf(limit, ProviderReply.ThrottleException.class))
                        .isNotNull());
        assertThat(requests).hasValueLessThanOrEqualTo(GitLabFeedbackCopyReader.CONCURRENT_POSITION_READS);
    }

    @Test
    void shouldRecognizeTheCommandBeforeItsSummaryButProtectAnotherReply() {
        var note = note().putNull("position");
        var discussion = note.path("discussion").path("notes");
        var nodes = (ArrayNode) discussion.path("nodes");
        nodes.removeAll();
        nodes.addObject().put("id", "gid://gitlab/DiscussionNote/87");
        nodes.addObject().put("id", "gid://gitlab/Note/1");
        var copy = new CopyReadRequest(COPY, "gid://gitlab/Note/1", "gid://gitlab/Discussion/1", MARKER, null);
        var target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1, null, 1L), "group/repo!3", HEAD);
        var command = new FeedbackTarget(target.item(), target.integration(), target.version(), 87L, target.place());
        var reader = reader(data(note), request -> Mono.just(answer(rest())));
        assertThat(reader.read(command, List.of(copy)).getFirst().status()).isEqualTo(CopyReadback.Status.FOUND);
        var restored = new CopyReadRequest(COPY, "gid://gitlab/Note/1", null, MARKER, null);
        assertThat(reader.read(command, List.of(restored)).getFirst().status()).isEqualTo(CopyReadback.Status.FOUND);
        assertThat(reader.read(target, List.of(copy)).getFirst().status()).isEqualTo(CopyReadback.Status.HUMAN_EDITED);

        ((ObjectNode) discussion.path("pageInfo")).put("hasNextPage", true);
        var replied = reader(data(note), request -> Mono.just(answer(rest())));
        assertThat(replied.read(command, List.of(copy)).getFirst().status())
                .isEqualTo(CopyReadback.Status.HUMAN_EDITED);
    }

    @Test
    void shouldProtectHumanEditsAndRepliesAndRefuseForeignMarkers() {
        var note = note();
        note.putObject("lastEditedBy").put("id", "gid://gitlab/User/2");
        assertThat(read(data(note), rest())).isEqualTo(CopyReadback.refused(COPY, CopyReadback.Status.HUMAN_EDITED));
        note = note();
        ((ArrayNode) note.path("discussion").path("notes").path("nodes"))
                .addObject()
                .put("id", "gid://gitlab/Note/2");
        assertThat(read(data(note), rest()).status()).isEqualTo(CopyReadback.Status.HUMAN_EDITED);
        note = note().put("body", "No retained marker");
        assertThat(read(data(note), rest()).status()).isEqualTo(CopyReadback.Status.NOT_OWNED);
    }

    @Test
    void shouldTellANoteOfAnotherAccountFromANoteThatIsNotTheRecordedOne() {
        var note = note();
        note.putObject("author").put("id", "gid://gitlab/User/2");
        assertThat(read(data(note), rest()).status()).isEqualTo(CopyReadback.Status.WRITTEN_BY_ANOTHER_ACCOUNT);
        assertThat(read(data(note.put("internal", true)), rest()).status()).isEqualTo(CopyReadback.Status.NOT_OWNED);
    }

    @Test
    void shouldProveAbsenceOnlyAfterTheWholeBoundedConnectionWasRead() {
        var data = data(note());
        ((ObjectNode) data.path("project").path("mergeRequest").path("notes")).putArray("nodes");
        assertThat(read(data, rest()).status()).isEqualTo(CopyReadback.Status.GONE);
        ((ObjectNode) data.path("project").path("mergeRequest").path("notes").path("pageInfo"))
                .put("hasPreviousPage", true)
                .put("startCursor", "same-page");
        assertThat(read(data, rest()).status()).isEqualTo(CopyReadback.Status.UNAVAILABLE);
    }

    @Test
    void shouldReadAnIssueNoteWithoutAReviewPosition() {
        var note = note();
        note.putNull("position");
        var data = data(note);
        ((ObjectNode) data.path("project")).set("issue", data.path("project").path("mergeRequest"));
        assertThat(read(data, rest(), true)).satisfies(actual -> {
            assertThat(actual.status()).isEqualTo(CopyReadback.Status.FOUND);
            assertThat(actual.renderedBody()).isEqualTo("<p>Actual rendered text</p>");
            assertThat(actual.anchor()).isNull();
        });
    }

    private static void assertFoundAt(ObjectNode data, ObjectNode rest, FeedbackAnchor cited) {
        assertThat(read(data, rest, false, List.of(request(COPY, 1, cited))))
                .singleElement()
                .satisfies(actual -> {
                    assertThat(actual.status()).isEqualTo(CopyReadback.Status.FOUND);
                    assertThat(actual.anchor()).isEqualTo(cited);
                });
    }

    private static CopyReadback read(ObjectNode data, ObjectNode rest) {
        return read(data, rest, false);
    }

    private static CopyReadback read(ObjectNode data, ObjectNode rest, boolean issue) {
        return read(data, rest, issue, List.of(request(COPY, 1, CITED))).getFirst();
    }

    private static CopyReadRequest request(UUID copy, int note, FeedbackAnchor cited) {
        return new CopyReadRequest(copy, "gid://gitlab/Note/" + note, "gid://gitlab/Discussion/1", MARKER, cited);
    }

    private static List<CopyReadback> read(
            ObjectNode data, ObjectNode rest, boolean issue, List<CopyReadRequest> copies) {
        return read(data, request -> Mono.just(answer(rest)), issue, copies);
    }

    /** Reads a package of two notes, the given one first. */
    private static List<Tuple> readTwo(ObjectNode first, ExchangeFunction rest) {
        var data = data(note());
        ((ArrayNode) data.path("project").path("mergeRequest").path("notes").path("nodes"))
                .add(first.put("id", "gid://gitlab/Note/2"));
        return read(data, rest, false, List.of(request(OTHER_COPY, 2, CITED), request(COPY, 1, CITED))).stream()
                .map(copy -> tuple(copy.copyId(), copy.status()))
                .toList();
    }

    private static List<CopyReadback.Status> readLargestPackage(ExchangeFunction rest) {
        var data = data(note());
        var notes = (ArrayNode)
                data.path("project").path("mergeRequest").path("notes").path("nodes");
        var copies = new ArrayList<CopyReadRequest>();
        copies.add(request(COPY, 1, CITED));
        for (int id = 2; id <= 31; id++) {
            notes.add(note().put("id", "gid://gitlab/Note/" + id));
            copies.add(request(new UUID(0, id), id, CITED));
        }
        return read(data, rest, false, copies).stream()
                .map(CopyReadback::status)
                .toList();
    }

    private static ClientResponse answer(ObjectNode body) {
        return ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body(body.toString())
                .build();
    }

    private static List<CopyReadback> read(
            ObjectNode data, ExchangeFunction rest, boolean issue, List<CopyReadRequest> copies) {
        return reader(data, rest).read(target(issue), copies);
    }

    private static FeedbackTarget target(boolean issue) {
        return ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1, "https://scm.example.test", 1L),
                issue ? "group/repo#3" : "group/repo!3",
                HEAD);
    }

    private static GitLabFeedbackCopyReader reader(ObjectNode data, ExchangeFunction rest) {
        var graphQl = mock(GitLabCalls.Access.class);
        when(graphQl.graphQl(any())).thenReturn(FeedbackReadbackFixtures.client("gitlab", data));
        return new GitLabFeedbackCopyReader(
                ScmFeedbackFixtures.resolver(),
                GitLabCallsFixture.withGraphQlOf(
                        graphQl, GitLabCallsFixture.answeredBy(1L, SERVER, "synthetic-test-credential", rest)));
    }

    private static ObjectNode data(ObjectNode note) {
        var data = MAPPER.createObjectNode();
        data.putObject("currentUser").put("id", "gid://gitlab/User/1");
        var notes = data.putObject("project").putObject("mergeRequest").putObject("notes");
        notes.putObject("pageInfo").put("hasPreviousPage", false).putNull("startCursor");
        notes.putArray("nodes").add(note);
        return data;
    }

    private static ObjectNode note() {
        var note = MAPPER.createObjectNode()
                .put("id", "gid://gitlab/Note/1")
                .put("body", "Actual provider text\n" + MARKER)
                .put("bodyHtml", "<p>Actual rendered text</p>")
                .put("updatedAt", GRAPHQL_TIME)
                .put("system", false)
                .put("internal", false)
                .put("resolved", false);
        note.putObject("author").put("id", "gid://gitlab/User/1");
        note.putNull("lastEditedBy");
        var discussion = note.putObject("discussion")
                .put("id", "gid://gitlab/Discussion/1")
                .put("resolved", false);
        var notes = discussion.putObject("notes");
        notes.putObject("pageInfo").put("hasNextPage", false);
        notes.putArray("nodes").addObject().put("id", "gid://gitlab/Note/1");
        var position = note.putObject("position")
                .put("newPath", "src/actual.ts")
                .put("oldPath", "src/actual.ts")
                .put("newLine", 14);
        position.putNull("oldLine");
        position.putObject("diffRefs").put("headSha", HEAD);
        return note;
    }

    private static ObjectNode rest() {
        var note = MAPPER.createObjectNode()
                .put("body", "Actual provider text\n" + MARKER)
                .put("updated_at", REST_TIME);
        var position = note.putObject("position")
                .put("head_sha", HEAD)
                .put("new_path", "src/actual.ts")
                .put("old_path", "src/actual.ts")
                .put("new_line", 14);
        position.putNull("old_line");
        var range = position.putObject("line_range");
        range.putObject("start").put("new_line", 12);
        range.putObject("end").put("new_line", 14);
        return note;
    }
}
