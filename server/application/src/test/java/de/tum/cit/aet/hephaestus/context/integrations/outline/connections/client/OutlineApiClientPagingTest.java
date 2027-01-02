package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.PageReader;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.GroupAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Person;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.PersonAccess;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Mono;

/**
 * The document-enumeration paging contract, which is a <em>data-loss</em> contract rather than a
 * networking detail.
 *
 * <p>{@code listDocuments} / {@code listArchivedDocuments} feed the reconcile's {@code seen} set, and the
 * tombstone-by-absence sweep then deletes every mirrored document that is not in it — dropping the body,
 * the content hash and the authorship columns, irreversibly, while stamping the collection as cleanly
 * synced. A listing that quietly stops short of the truth is therefore indistinguishable, downstream, from
 * "the admin deleted those documents". So it must not be able to stop short quietly: a malformed page or an
 * exhausted page cap raises {@link OutlineApiException}, which the sync records on the collection and which
 * skips the sweep entirely.
 */
class OutlineApiClientPagingTest extends BaseUnitTest {

    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String TOKEN = "ol_api_secret";
    private static final String COLLECTION_ID = "col-1";

    /** Outline's page size; the client asks for exactly this many, so a full page means "there may be more". */
    private static final int PAGE_LIMIT = 100;

    /** A full page of {@code PAGE_LIMIT} minimal documents — enough to keep the pager asking for the next one. */
    private static String fullPage(int page) {
        String rows = IntStream.range(0, PAGE_LIMIT)
                .mapToObj(i -> "{\"id\":\"doc-" + page + "-" + i + "\",\"updatedAt\":\"2026-01-01T00:00:00.000Z\"}")
                .collect(Collectors.joining(","));
        return "{\"data\":[" + rows + "]}";
    }

    /** A client whose every call answers with {@code bodyForCall.apply(callIndex)}. */
    private static OutlineApiClient clientAnswering(IntFunction<String> bodyForCall, AtomicInteger calls) {
        ExchangeFunction exchange = request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body(bodyForCall.apply(calls.getAndIncrement()))
                .build());
        return OutlineClientFixture.client(exchange, SERVER_URL);
    }

    @Test
    void shouldRejectAShiftedActivityBoundaryAndAcceptOneStableOverlap() {
        var calls = new AtomicInteger();
        var stable = clientAnswering(page -> page == 0 ? fullPage(0) : """
            {"data":[{"id":"doc-0-99","updatedAt":"2026-01-01T00:00:00.000Z"},{"id":"next"}]}
            """, calls);
        assertThat(OutlineActivity.comments(stable, SERVER_URL, TOKEN, "doc", Supplier::get))
                .hasSize(101);
        assertThat(calls).hasValue(2);
        var shifted = clientAnswering(OutlineApiClientPagingTest::fullPage, new AtomicInteger());
        assertThatThrownBy(() -> OutlineActivity.comments(shifted, SERVER_URL, TOKEN, "doc", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldBindAReplyToItsDocumentAndIgnoreRichTextAttributes() {
        String body = """
            {"data":[{"id":"a","createdById":"author","documentId":"doc","anchorText":"passage",
            "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:01Z",
            "data":{"type":"doc","content":[{"type":"paragraph","content":[
            {"type":"mention","attrs":{"label":"hidden"}},{"type":"text","text":"words"}]}]}},
            {"id":"b","parentCommentId":"a","documentId":"doc","createdById":"peer",
            "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:01Z",
            "data":{"type":"doc","content":[{"type":"text","text":"answer"}]}}]}
            """;
        var rows = OutlineActivity.comments(
                clientAnswering(page -> body, new AtomicInteger()), SERVER_URL, TOKEN, "doc", Supplier::get);
        var comments = GrantedOutlineContent.comments("doc", rows);
        assertThat(comments.getFirst().body()).isEqualTo("words");
        assertThat(comments.getFirst().anchor()).isEqualTo("passage");
        assertThat(comments.getLast().parent()).isEqualTo("a");
        assertThatThrownBy(() -> GrantedOutlineContent.comments("other", rows)).isInstanceOf(OutlineApiException.class);
        assertThatThrownBy(() -> GrantedOutlineContent.comments("doc", List.of(rows.getLast())))
                .isInstanceOf(OutlineApiException.class);
        rows.getFirst().setData("unstructured");
        assertThatThrownBy(() -> GrantedOutlineContent.comments("doc", rows)).isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldKeepOnlyDatedNativeRevisionsOfTheRequestedDocument() {
        var client = clientAnswering(page -> """
            {"data":[{"id":"r","createdAt":"2026-01-01T00:00:00Z","documentId":"doc","createdById":"editor"},
            {"id":"gone","deletedAt":"2026-01-01T00:00:01Z","documentId":"doc"}]}
            """, new AtomicInteger());
        var rows = OutlineActivity.revisions(client, SERVER_URL, TOKEN, "doc", Supplier::get);
        var revisions = GrantedOutlineContent.revisions("doc", rows);
        assertThat(revisions).hasSize(1);
        assertThat(revisions.getFirst().id()).isEqualTo("r");
        assertThat(revisions.getFirst().author()).isEqualTo("editor");
        assertThatThrownBy(() -> GrantedOutlineContent.revisions("other", rows))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldStopBeforePageTwoWhenTheGrantChanges() {
        var calls = new AtomicInteger();
        var client = clientAnswering(page -> page == 0 ? fullPage(0) : "{\"data\":[]}", calls);
        assertStopsAfterFirstAttempt(client, calls);
        // An independent request must not inherit the previous check.
        assertThat(client.listDocuments(SERVER_URL, TOKEN, COLLECTION_ID, Supplier::get))
                .isEmpty();
        assertThat(calls).hasValue(2);
    }

    @Test
    void shouldStopBeforeRetryingAnUnavailableProviderAfterRotation() {
        var calls = new AtomicInteger();
        ExchangeFunction exchange = request -> {
            calls.incrementAndGet();
            return Mono.just(
                    ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE).build());
        };
        var client = OutlineClientFixture.client(exchange, SERVER_URL);
        assertStopsAfterFirstAttempt(client, calls);
    }

    private static void assertStopsAfterFirstAttempt(OutlineApiClient client, AtomicInteger calls) {
        var access = mock(OutlineKeys.class);
        var grant = OutlineClientFixture.access(
                42L, "team", SERVER_URL, new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 3L));
        doAnswer(_ -> {
                    if (calls.get() > 0) throw new ConnectionEndedException(42L);
                    return null;
                })
                .when(access)
                .requireCurrent(grant, ConnectionPurpose.WORK);

        assertThatThrownBy(() -> OutlineKeys.Attempt.call(
                        access, grant, () -> client.listDocuments(SERVER_URL, TOKEN, COLLECTION_ID, Supplier::get)))
                .isInstanceOf(ConnectionEndedException.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void listDocuments_pagesUntilAShortPage_andReturnsEverything() {
        AtomicInteger calls = new AtomicInteger();
        OutlineApiClient client = clientAnswering(
                call -> call == 0
                        ? fullPage(0)
                        : "{\"data\":[{\"id\":\"doc-tail\",\"updatedAt\":\"2026-01-01T00:00:00.000Z\"}]}",
                calls);

        List<?> metas = client.listDocuments(SERVER_URL, TOKEN, COLLECTION_ID, Supplier::get);

        assertThat(metas).hasSize(PAGE_LIMIT + 1);
        assertThat(calls).hasValue(2);
    }

    @Test
    void listDocuments_emptyCollection_isNotAnError() {
        AtomicInteger calls = new AtomicInteger();
        OutlineApiClient client = clientAnswering(call -> "{\"data\":[]}", calls);

        assertThat(client.listDocuments(SERVER_URL, TOKEN, COLLECTION_ID, Supplier::get))
                .isEmpty();
        assertThat(calls).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"data\":null}", "{\"data\":[{}]}", "{\"data\":[{\"id\":\" \"}]}"})
    void shouldRejectAnIncompleteCollectionPage(String second) {
        var client = clientAnswering(page -> page == 0 ? fullPage(0) : second, new AtomicInteger());
        assertThatThrownBy(() -> client.listCollections(SERVER_URL, TOKEN, Person.REGISTRATION))
                .isInstanceOf(OutlineApiException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"data\":null}"})
    void shouldRejectAMissingDocumentTree(String body) {
        var client = clientAnswering(page -> body, new AtomicInteger());
        assertThatThrownBy(() -> client.listCollectionDocuments(SERVER_URL, TOKEN, COLLECTION_ID))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldAcceptAnEmptyDocumentTree() {
        var client = clientAnswering(page -> "{\"data\":[]}", new AtomicInteger());
        assertThat(client.listCollectionDocuments(SERVER_URL, TOKEN, COLLECTION_ID))
                .isEmpty();
    }

    @Test
    void shouldShareOneDeadlineAcrossRegistrationPages() {
        var clock = MutableClock.atFixedInstant();
        var calls = new AtomicInteger();
        var client = OutlineClientFixture.client(
                request -> {
                    clock.advance(Duration.ofSeconds(5));
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header("Content-Type", "application/json")
                            .body(fullPage(calls.getAndIncrement()))
                            .build());
                },
                clock,
                SERVER_URL);

        assertThatThrownBy(() -> client.listCollections(SERVER_URL, TOKEN, Person.REGISTRATION))
                .isInstanceOf(OutlineApiException.class)
                .hasMessageContaining("timed out");
        assertThat(calls).hasValue(3);
    }

    @Test
    void shouldKeepTheLastAnswerForACollectionThatMovesToTheNextPage() {
        var client = clientAnswering(
                page -> page == 0 ? fullPage(0) : "{\"data\":[{\"id\":\"doc-0-99\",\"name\":\"updated\"}]}",
                new AtomicInteger());
        var rows = client.listCollections(SERVER_URL, TOKEN, Supplier::get);
        assertThat(rows).hasSize(PAGE_LIMIT);
        assertThat(rows.getLast().getName()).isEqualTo("updated");
    }

    @Test
    void shouldStopAtThePageCapOnlyForThePicker() {
        var calls = new AtomicInteger();
        var full = fullPage(0);
        var client = clientAnswering(page -> full, calls);
        assertThat(client.listCollections(SERVER_URL, TOKEN, Person.PICKER)).hasSize(PAGE_LIMIT);
        assertThat(calls).hasValue(5);
        assertThatThrownBy(() -> client.listCollections(SERVER_URL, TOKEN, Supplier::get))
                .isInstanceOf(OutlineApiException.class)
                .hasMessageContaining("page limit");
    }

    @Test
    void listDocuments_pageWithoutADataArray_throwsRatherThanTruncatingTheListing() {
        // A page with no data array must fail: treating it as the end of the listing would let the reconcile
        // count a truncated enumeration as clean and tombstone every document past the short read.
        AtomicInteger calls = new AtomicInteger();
        OutlineApiClient client = clientAnswering(call -> (call == 0 ? fullPage(0) : "{}"), calls);

        assertThatThrownBy(() -> client.listDocuments(SERVER_URL, TOKEN, COLLECTION_ID, Supplier::get))
                .isInstanceOf(OutlineApiException.class)
                .hasMessageContaining("documents.list")
                .hasMessageContaining(COLLECTION_ID);
    }

    @Test
    void listArchivedDocuments_pageWithoutADataArray_throwsRatherThanTruncatingTheListing() {
        AtomicInteger calls = new AtomicInteger();
        OutlineApiClient client = clientAnswering(call -> "{}", calls);

        assertThatThrownBy(() -> client.listArchivedDocuments(SERVER_URL, TOKEN, COLLECTION_ID, Supplier::get))
                .isInstanceOf(OutlineApiException.class)
                .hasMessageContaining("archived");
    }

    @Test
    void listDocuments_pageCapExhausted_throwsRatherThanReturningATruncatedListing() {
        // Every page comes back full, so the pager never sees an end. Hitting the safety cap means the
        // listing is, by construction, incomplete — the one thing the tombstone sweep must never be fed.
        AtomicInteger calls = new AtomicInteger();
        OutlineApiClient client = clientAnswering(OutlineApiClientPagingTest::fullPage, calls);

        assertThatThrownBy(() -> client.listDocuments(SERVER_URL, TOKEN, COLLECTION_ID, Supplier::get))
                .isInstanceOf(OutlineApiException.class)
                .hasMessageContaining("page cap");
    }

    /** Outline counts requests for each time window, so a long list meets the limit more than once. */
    @ParameterizedTest
    @EnumSource(PagedList.class)
    void shouldAskForTheSamePageAgainWhenALimitStoppedIt(PagedList list) {
        var clock = MutableClock.atFixedInstant();
        var outline = new LimitedOutline(clock, 2);
        var client = OutlineClientFixture.client(outline, clock, SERVER_URL);

        assertThat(list.read(client, waiting(clock))).hasSize(LimitedOutline.ROWS);

        // Two pages fit into each window. The third request of a window is refused, and the next window starts with it.
        int step = list.step;
        assertThat(outline.offsets).containsExactly(0, step, 2 * step, 2 * step, 3 * step, 4 * step, 4 * step);
    }

    @ParameterizedTest
    @EnumSource(PagedList.class)
    void shouldReturnNoPartOfAListThatALimitStopped(PagedList list) {
        var clock = MutableClock.atFixedInstant();
        var outline = new LimitedOutline(clock, 2);
        var client = OutlineClientFixture.client(outline, clock, SERVER_URL);

        assertThatThrownBy(() -> list.read(client, Supplier::get)).isInstanceOf(ThrottleException.class);
    }

    /** The sweep erases an archived document that the list does not name. */
    @Test
    void shouldFailWhenADocumentLeavesTheArchiveBetweenTwoPages() {
        var clock = MutableClock.atFixedInstant();
        var outline = new LimitedOutline(clock, 1);
        var client = OutlineClientFixture.client(outline, clock, SERVER_URL);

        assertThatThrownBy(() -> client.listArchivedDocuments(
                        SERVER_URL, TOKEN, COLLECTION_ID, waiting(clock, () -> outline.restore("row-7"))))
                .isInstanceOf(OutlineApiException.class)
                .hasMessageContaining("changed while Hephaestus read them");
    }

    @Test
    void shouldReadEachDocumentOnceWhenAnotherIsArchivedBetweenTwoPages() {
        var clock = MutableClock.atFixedInstant();
        var outline = new LimitedOutline(clock, 1);
        var client = OutlineClientFixture.client(outline, clock, SERVER_URL);
        var expected = outline.rows.stream().map(Row::id).toList();
        var archived = new AtomicInteger();

        var read = client.listArchivedDocuments(
                SERVER_URL,
                TOKEN,
                COLLECTION_ID,
                waiting(clock, () -> outline.archive("new-" + archived.getAndIncrement())));

        assertThat(read).extracting(OutlineDocumentModel::getId).containsExactlyElementsOf(expected);
    }

    /** Outline saves the archived children of a document again when somebody archives it. */
    @Test
    void shouldReadAnArchivedDocumentThatChangesBeforeItsPageIsRead() {
        var clock = MutableClock.atFixedInstant();
        var outline = new LimitedOutline(clock, 1);
        var client = OutlineClientFixture.client(outline, clock, SERVER_URL);

        var read = client.listArchivedDocuments(SERVER_URL, TOKEN, COLLECTION_ID, waiting(clock, () -> {
            outline.archive("parent-" + clock.instant());
            outline.change("row-350");
        }));

        assertThat(read).extracting(OutlineDocumentModel::getId).contains("row-350");
    }

    /** Imported documents can have the same time of creation, and the database orders those as it likes. */
    @Test
    void shouldReadEachArchivedDocumentWhenSomeHaveTheSameTimeOfCreation() {
        var clock = MutableClock.atFixedInstant();
        var outline = new LimitedOutline(clock, Integer.MAX_VALUE);
        outline.createTogether(90, PAGE_LIMIT - 2);
        var client = OutlineClientFixture.client(outline, clock, SERVER_URL);

        var read = client.listArchivedDocuments(SERVER_URL, TOKEN, COLLECTION_ID, waiting(clock));

        assertThat(read)
                .extracting(OutlineDocumentModel::getId)
                .containsExactlyInAnyOrderElementsOf(
                        outline.rows.stream().map(Row::id).toList());
    }

    @Test
    void shouldFailWhenTooManyArchivedDocumentsHaveTheSameTimeOfCreation() {
        var clock = MutableClock.atFixedInstant();
        var outline = new LimitedOutline(clock, Integer.MAX_VALUE);
        outline.createTogether(90, PAGE_LIMIT - 1);
        var client = OutlineClientFixture.client(outline, clock, SERVER_URL);

        assertThatThrownBy(() -> client.listArchivedDocuments(SERVER_URL, TOKEN, COLLECTION_ID, waiting(clock)))
                .isInstanceOf(OutlineApiException.class)
                .hasMessageContaining("same time of creation");
    }

    private enum PagedList {
        COLLECTIONS(PAGE_LIMIT) {
            @Override
            List<?> read(OutlineApiClient client, PageReader pages) {
                return client.listCollections(SERVER_URL, TOKEN, pages);
            }
        },
        DOCUMENTS(PAGE_LIMIT) {
            @Override
            List<?> read(OutlineApiClient client, PageReader pages) {
                return client.listDocuments(SERVER_URL, TOKEN, COLLECTION_ID, pages);
            }
        },
        /** Each page starts with the last two rows of the page before it. */
        ARCHIVED_DOCUMENTS(PAGE_LIMIT - 2) {
            @Override
            List<?> read(OutlineApiClient client, PageReader pages) {
                return client.listArchivedDocuments(SERVER_URL, TOKEN, COLLECTION_ID, pages);
            }
        };

        private final int step;

        PagedList(int step) {
            this.step = step;
        }

        abstract List<?> read(OutlineApiClient client, PageReader pages);
    }

    /** Waits as a job does, on the clock of the test. */
    private static PageReader waiting(MutableClock clock) {
        return waiting(clock, () -> {});
    }

    private static PageReader waiting(MutableClock clock, Runnable meanwhile) {
        return new PageReader() {
            @Override
            public <T extends @Nullable Object> T read(Supplier<T> page) {
                try {
                    return page.get();
                } catch (ThrottleException limited) {
                    clock.advance(Duration.between(clock.instant(), limited.until()));
                    meanwhile.run();
                    return page.get();
                }
            }
        };
    }

    /** A higher number is a later time. */
    private record Row(String id, int createdAt, int updatedAt) {}

    /** Answers the page at the offset and in the order of the request, and refuses more requests than one minute allows. */
    private static final class LimitedOutline implements ExchangeFunction {
        private static final int ROWS = 401;

        private final List<Row> rows = IntStream.range(0, ROWS)
                .mapToObj(row -> new Row("row-" + row, -row, -row))
                .collect(Collectors.toCollection(ArrayList::new));
        private final List<Integer> offsets = new ArrayList<>();
        private final Clock clock;
        private final int allowed;
        private Instant windowEnd = Instant.MIN;
        private int used;
        private int now;

        LimitedOutline(Clock clock, int allowed) {
            this.clock = clock;
            this.allowed = allowed;
        }

        @Override
        public Mono<ClientResponse> exchange(ClientRequest request) {
            var body = new MockClientHttpRequest(request.method(), request.url());
            return request.writeTo(body, ExchangeStrategies.withDefaults())
                    .then(Mono.defer(body::getBodyAsString))
                    .map(json -> answer(JsonPath.<Integer>read(json, "$.offset"), json.contains("\"createdAt\"")));
        }

        /** Gives {@code count} rows from {@code first} on the same time of creation. */
        void createTogether(int first, int count) {
            for (int row = first; row < first + count; row++) rows.set(row, new Row("row-" + row, -first, -row));
        }

        void archive(String id) {
            now++;
            rows.add(new Row(id, now, now));
        }

        void restore(String id) {
            rows.removeIf(row -> row.id().equals(id));
        }

        void change(String id) {
            now++;
            rows.replaceAll(row -> row.id().equals(id) ? new Row(id, row.createdAt(), now) : row);
        }

        private ClientResponse answer(int offset, boolean byCreation) {
            offsets.add(offset);
            if (!clock.instant().isBefore(windowEnd)) {
                windowEnd = clock.instant().plusSeconds(60);
                used = 0;
            }
            if (used++ >= allowed) {
                return ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                        .header("Retry-After", "60")
                        .build();
            }
            // Outline gives rows with the same time in no fixed order, so each request turns it around.
            Comparator<Row> byId = Comparator.comparing(Row::id);
            String page = rows.stream()
                    .sorted(Comparator.<Row>comparingInt(byCreation ? Row::createdAt : Row::updatedAt)
                            .reversed()
                            .thenComparing(offsets.size() % 2 == 0 ? byId : byId.reversed()))
                    .skip(offset)
                    .limit(PAGE_LIMIT)
                    .map(row -> "{\"id\":\"%s\",\"createdAt\":\"%s\"}"
                            .formatted(row.id(), Instant.EPOCH.plusSeconds(row.createdAt())))
                    .collect(Collectors.joining(","));
            return ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("{\"data\":[" + page + "]}")
                    .build();
        }
    }

    // The lists of who can open a collection. A stored list replaces the one before it, so a list that Outline did not
    // complete, or that names something else, must fail and not look like a shorter list.
    private static final String PEOPLE = """
        {"pagination":{"offset":0,"limit":100,"total":2},"data":{"users":[{"id":"ada","name":"Ada"}],"memberships":[
          {"id":"m1","userId":"ada","collectionId":"col","permission":"read_write"},
          {"id":"m2","userId":"bob","collectionId":"col","permission":"admin"}]}}
        """;

    private static String page(String data, int total) {
        return "{\"pagination\":{\"offset\":0,\"limit\":100,\"total\":" + total + "}," + data.substring(1);
    }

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
        var access = OutlineMemberships.collectionAccess(client(PEOPLE, """
                {"pagination":{"offset":0,"limit":100,"total":1},"data":{"groups":[{"id":"g1","name":"Writers"}],
                  "groupMemberships":[{"id":"gm1","groupId":"g1","collectionId":"col","permission":"read"}]}}
                """), SERVER_URL, TOKEN, "col", Supplier::get);

        assertThat(access.people())
                .containsExactly(new PersonAccess("ada", "read_write"), new PersonAccess("bob", "admin"));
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
        var client = client(page(people, people.contains("},{") ? 2 : 1), page(NO_GROUPS, 0));

        assertThatThrownBy(() -> OutlineMemberships.collectionAccess(client, SERVER_URL, TOKEN, "col", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldFailForAGroupThatOutlineDoesNotName() {
        var client = client(PEOPLE, """
                {"pagination":{"offset":0,"limit":100,"total":1},"data":{"groups":[],"groupMemberships":[{"id":"gm1","groupId":"g1","collectionId":"col","permission":"read"}]}}
                """);

        assertThatThrownBy(() -> OutlineMemberships.collectionAccess(client, SERVER_URL, TOKEN, "col", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }

    private static String members(int from, int to) {
        return "{\"pagination\":{\"offset\":" + from + ",\"limit\":100,\"total\":120},\"data\":{\"groupMemberships\":["
                + IntStream.range(from, to)
                        .mapToObj(i -> "{\"id\":\"" + "a".repeat(36) + "-" + "b".repeat(36) + "\",\"userId\":\"user-"
                                + i + "\",\"groupId\":\"g1\"}")
                        .collect(Collectors.joining(","))
                + "]}}";
    }

    @Test
    void shouldReadTheMembersOfAGroupOverPagesThatOverlapByOne() {
        var asked = new ArrayList<String>();
        var client = client((method, call) -> call == 0 ? members(0, 100) : members(99, 120), asked);

        assertThat(OutlineMemberships.groupMembers(client, SERVER_URL, TOKEN, "g1", Supplier::get))
                .hasSize(120)
                .startsWith("user-0")
                .endsWith("user-119");
        assertThat(asked).containsExactly("groups.memberships", "groups.memberships");
    }

    @Test
    void shouldFailWhenAMemberMovedBetweenTwoPages() {
        var client = client((method, call) -> call == 0 ? members(0, 100) : members(100, 120), new ArrayList<>());

        assertThatThrownBy(() -> OutlineMemberships.groupMembers(client, SERVER_URL, TOKEN, "g1", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void shouldFailForAMemberOfAnotherGroup() {
        var client = client(
                (method, call) ->
                        "{\"pagination\":{\"offset\":0,\"limit\":100,\"total\":1},\"data\":{\"groupMemberships\":[{\"id\":\"x\",\"userId\":\"ada\",\"groupId\":\"g2\"}]}}",
                new ArrayList<>());

        assertThatThrownBy(() -> OutlineMemberships.groupMembers(client, SERVER_URL, TOKEN, "g1", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }

    @Test
    void listsOnlyActiveDocumentUsersAndChecksTheRequestedUser() {
        var requests = new ArrayList<String>();
        ExchangeFunction exchange = request -> {
            assertThat(request.url().getPath()).isEqualTo("/api/documents.users");
            var body = new MockClientHttpRequest(request.method(), request.url());
            return request.writeTo(body, ExchangeStrategies.withDefaults())
                    .then(Mono.defer(body::getBodyAsString))
                    .map(json -> {
                        requests.add(json);
                        String rows = requests.size() == 1 ? """
                            {"data":[{"id":"direct","role":"guest","isSuspended":false},
                            {"id":"via-group","role":"member","isSuspended":false},
                            {"id":"suspended","role":"admin","isSuspended":true},
                            {"id":"deleted","role":"member","isSuspended":false,"deletedAt":"2026-01-01T00:00:00Z"}]}
                            """ : """
                            {"data":[{"id":"direct","role":"guest","isSuspended":false}]}
                            """;
                        return ClientResponse.create(HttpStatus.OK)
                                .header("Content-Type", "application/json")
                                .body(page(rows, requests.size() == 1 ? 4 : 1))
                                .build();
                    });
        };
        var client = OutlineClientFixture.client(exchange, SERVER_URL);
        assertThat(OutlineMemberships.documentUsers(client, SERVER_URL, TOKEN, "doc", null, Supplier::get))
                .containsExactly(new DocumentUser("direct", true), new DocumentUser("via-group", false));
        assertThat(OutlineMemberships.documentUsers(client, SERVER_URL, TOKEN, "doc", "direct", Supplier::get))
                .containsExactly(new DocumentUser("direct", true));
        assertThatThrownBy(() ->
                        OutlineMemberships.documentUsers(client, SERVER_URL, TOKEN, "doc", "other", Supplier::get))
                .isInstanceOf(OutlineApiException.class);
        assertThat(requests)
                .hasSize(3)
                .allSatisfy(
                        json -> assertThat(JsonPath.<String>read(json, "$.id")).isEqualTo("doc"));
        assertThat(requests.getFirst()).doesNotContain("userId");
        assertThat(JsonPath.<String>read(requests.get(1), "$.userId")).isEqualTo("direct");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"data\":[]}",
                "{\"data\":[{\"id\":\"ada\",\"role\":\"member\"}]}",
                "{\"data\":[{\"id\":\"ada\",\"role\":\"unknown\",\"isSuspended\":false}]}",
                "{\"data\":[null]}"
            })
    void refusesIncompleteOrInvalidDocumentUsers(String data) {
        var client = clientAnswering(i -> page(data, 1), new AtomicInteger());
        assertThatThrownBy(
                        () -> OutlineMemberships.documentUsers(client, SERVER_URL, TOKEN, "doc", null, Supplier::get))
                .isInstanceOf(OutlineApiException.class);
    }
}
