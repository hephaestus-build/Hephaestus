package de.tum.cit.aet.hephaestus.work.sync.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceStatusFixture;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.Disposable;

/** An open sync stream sends nothing more once the account that opened it lost the access. */
@Tag("integration")
class SyncStreamAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SyncEventHub hub;

    private final List<Stream> opened = new CopyOnWriteArrayList<>();
    private Workspace workspace;
    private long admin;
    private long instanceAdmin;

    private record Stream(List<ServerSentEvent<String>> events, AtomicBoolean ended, Disposable subscription) {

        boolean connected() {
            return events.stream().anyMatch(event -> "connected".equals(event.comment()));
        }

        List<ServerSentEvent<String>> hints() {
            return events.stream().filter(event -> event.data() != null).toList();
        }
    }

    /** How the access that opened the stream ends for one account. */
    enum Loss {
        DEMOTED("UPDATE membership SET role = 'MEMBER' WHERE account_id = ?"),
        LEFT("UPDATE membership SET left_at = now() WHERE account_id = ?"),
        BLOCKED("UPDATE account SET status = 'BLOCKED' WHERE id = ?");

        private final String sql;

        Loss(String sql) {
            this.sql = sql;
        }
    }

    @BeforeEach
    void setUpWorkspace() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        workspace = createWorkspace(
                "stream-" + suffix, "Stream", "stream", AccountType.ORG, persistUser("stream-owner-" + suffix));
        admin = Objects.requireNonNull(persistAccount("Admin " + suffix).getId());
        workspaceMembershipService.createMembership(workspace, admin, WorkspaceRole.ADMIN);
        instanceAdmin = Objects.requireNonNull(
                persistInstanceAdmin("Instance admin " + suffix).getId());
    }

    @AfterEach
    void closeStreams() {
        opened.forEach(stream -> stream.subscription().dispose());
    }

    @ParameterizedTest
    @EnumSource(Loss.class)
    void shouldEndOnlyTheStreamOfTheAccountThatLostItsAccessWhenAHintArrives(Loss loss) {
        Stream lost = open("mock-jwt-member-" + admin);
        // An instance admin without a membership holds the stream through elevation, and keeps it.
        Stream kept = open("mock-jwt-admin-" + instanceAdmin);
        jdbc.update(loss.sql, admin);

        publish();

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(lost.ended()).isTrue();
            assertThat(kept.hints()).hasSize(1);
        });
        assertThat(lost.hints()).isEmpty();
        assertThat(kept.ended()).isFalse();
    }

    @Test
    void shouldEndTheStreamOfAnInstanceAdminWhenTheRoleIsRevoked() {
        Stream lost = open("mock-jwt-admin-" + instanceAdmin);
        Stream kept = open("mock-jwt-member-" + admin);
        jdbc.update("UPDATE account SET app_role = 'USER' WHERE id = ?", instanceAdmin);

        publish();

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(lost.ended()).isTrue();
            assertThat(kept.hints()).hasSize(1);
        });
        assertThat(lost.hints()).isEmpty();
        assertThat(kept.ended()).isFalse();
    }

    @Test
    void shouldKeepTheStreamWhenAnInstanceAdminIsAPlainMember() {
        workspaceMembershipService.createMembership(workspace, instanceAdmin, WorkspaceRole.MEMBER);
        Stream kept = open("mock-jwt-admin-" + instanceAdmin);

        publish();

        await().atMost(WAIT).untilAsserted(() -> assertThat(kept.hints()).hasSize(1));
        assertThat(kept.ended()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = WorkspaceStatus.class,
            names = {"SUSPENDED", "PURGED"})
    void shouldEndEveryStreamWhenTheWorkspaceNoLongerServesItsRoutes(WorkspaceStatus status) {
        Stream member = open("mock-jwt-member-" + admin);
        Stream elevated = open("mock-jwt-admin-" + instanceAdmin);
        workspaces.saveAndFlush(WorkspaceStatusFixture.withStatus(
                workspaces.findById(workspace.getId()).orElseThrow(), status));

        publish();

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(member.ended()).isTrue();
            assertThat(elevated.ended()).isTrue();
        });
        assertThat(member.hints()).isEmpty();
        assertThat(elevated.hints()).isEmpty();
    }

    private void publish() {
        hub.publish(workspace.getId(), new SyncEventHint("job", 1L));
    }

    private Stream open(String token) {
        List<ServerSentEvent<String>> events = new CopyOnWriteArrayList<>();
        AtomicBoolean ended = new AtomicBoolean();
        Disposable subscription = client.get()
                .uri("/workspaces/{slug}/sync/events", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(new ParameterizedTypeReference<ServerSentEvent<String>>() {})
                .getResponseBody()
                .subscribe(events::add, failure -> ended.set(true), () -> ended.set(true));
        Stream stream = new Stream(events, ended, subscription);
        opened.add(stream);
        await().atMost(WAIT).until(stream::connected);
        return stream;
    }
}
