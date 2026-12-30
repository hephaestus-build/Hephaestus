package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.io.IOException;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

class GitLabDiffVersionSourceTest extends BaseUnitTest {

    private static final String BASE = "a".repeat(40);
    private static final String START = "b".repeat(40);
    private static final String HEAD = "c".repeat(40);
    private static final String OTHER = "d".repeat(40);

    private MockWebServer gitlab;
    private GitLabDiffVersionSource reader;
    private final ActiveConnections sources = mock();

    @BeforeEach
    void setUp() throws IOException {
        gitlab = new MockWebServer();
        gitlab.start();
        var calls = GitLabCallsFixture.over(
                GitLabCallsFixture.connected(1L, gitlab.url("/").toString(), "glpat-secret"), WebClient::builder);
        lenient()
                .when(sources.findForRequests(1L, 5L))
                .thenReturn(Optional.of(gitLab(5L, 41L, gitlab.url("/").toString())));
        reader = new GitLabDiffVersionSource(calls, sources);
    }

    @AfterEach
    void tearDown() throws IOException {
        gitlab.close();
    }

    @Test
    void shouldCaptureTheNewestMatchingVersionWithoutFetchingItsFileContents() {
        answer("[" + entry(9, OTHER) + "," + entry(8, HEAD) + "," + entry(7, HEAD) + "]");
        var version = reader.capture(1L, 5L, "group/project", 42, BASE, HEAD);
        assertThat(version.id()).isEqualTo(8);
        assertThat(version.base()).isEqualTo(BASE);
        assertThat(version.start()).isEqualTo(START);
        assertThat(version.head()).isEqualTo(HEAD);
        assertThat(gitlab.getRequestCount()).isOne();
    }

    @Test
    void shouldNotReadTheNextPageFromAnotherConnection() {
        var connections = GitLabCallsFixture.connected(1L, gitlab.url("/").toString(), "glpat-secret");
        var calls = GitLabCallsFixture.over(connections, WebClient::builder);
        gitlab.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                connections.disconnect(1L);
                return new MockResponse.Builder()
                        .addHeader("Content-Type", "application/json")
                        .body(page(100, OTHER))
                        .build();
            }
        });

        assertThatThrownBy(() ->
                        new GitLabDiffVersionSource(calls, sources).capture(1L, 5L, "group/project", 42, BASE, HEAD))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
        assertThat(gitlab.getRequestCount()).isOne();
    }

    @Test
    void shouldSendNothingWithoutAnActiveGitLabConnection() {
        var reader = new GitLabDiffVersionSource(
                GitLabCallsFixture.over(mock(StoredCredentials.class), WebClient::builder), mock());

        assertThatThrownBy(() -> reader.capture(1L, 5L, "group/project", 42, BASE, HEAD))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
        assertThat(gitlab.getRequestCount()).isZero();
    }

    @Test
    void shouldRefuseAnIncompleteStartShaAtCapture() {
        answer("[" + entry(7, HEAD).replace(START, "incomplete") + "]");
        assertThatThrownBy(() -> reader.capture(1L, 5L, "group/project", 42, BASE, HEAD))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
    }

    @Test
    void shouldRefuseAnEmptyResponseAnInvalidEntryOrAMissingPair() {
        gitlab.enqueue(new MockResponse.Builder().code(200).build());
        answer("[null]");
        answer("[" + entry(0, HEAD) + "]");
        answer("[" + entry(1, OTHER) + "]");
        for (int attempt = 0; attempt < 4; attempt++) {
            assertThatThrownBy(() -> reader.capture(1L, 5L, "group/project", 42, BASE, HEAD))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
        }
    }

    @Test
    void shouldStopAtThePageBudget() {
        for (int page = 0; page < 50; page++) answer(page(100, OTHER));
        assertThatThrownBy(() -> reader.capture(1L, 5L, "group/project", 42, BASE, HEAD))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
        assertThat(gitlab.getRequestCount()).isEqualTo(50);
    }

    private void answer(String json) {
        gitlab.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body(json)
                .build());
    }

    private static String page(int size, String head) {
        return IntStream.rangeClosed(1, size)
                .mapToObj(id -> entry(id, head))
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static String entry(int id, String head) {
        return "{\"id\":" + id + ",\"head_commit_sha\":\"" + head + "\",\"base_commit_sha\":\"" + BASE
                + "\",\"start_commit_sha\":\"" + START + "\"}";
    }
}
