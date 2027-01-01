package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The API lists the failed events of the inbox and queues one again on a replay. */
class FailedEventIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private FailedEventService service;

    @Autowired
    private ProviderEventPersonDataCatalog privacy;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AuthEventRepository authEvents;

    @Autowired
    private WebTestClient client;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private ProviderEventConsumerProperties properties;

    private Workspace workspace;
    private Workspace other;
    private String slug;

    @BeforeEach
    void setUp() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        var owner = persistUser("admin");
        slug = "failed-events-a-" + unique;
        workspace = createWorkspace(slug, "Events A", "events-a-" + unique, AccountType.ORG, owner);
        other = createWorkspace("failed-events-b-" + unique, "Events B", "events-b-" + unique, AccountType.ORG, owner);
    }

    @Test
    @WithAdminUser
    void shouldListAWorkspacesFailedEventsAndKeepThemOutOfOtherWorkspaces() {
        long id = dead(workspace.getId(), "private-canary");

        assertThat(service.listWorkspace(workspace.getId(), null, 100).content())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.id()).isEqualTo(id);
                    assertThat(row.provider()).isEqualTo(IntegrationKind.GITHUB);
                    assertThat(row.errorClass()).isEqualTo("com.example.Failure");
                });
        assertThat(service.listWorkspace(other.getId(), null, 100).content()).isEmpty();
        client.get()
                .uri("/workspaces/{slug}/failed-events", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(id)
                .jsonPath("$.content[0].provider")
                .isEqualTo("GITHUB")
                .jsonPath("$.content[0].payload")
                .doesNotExist()
                .jsonPath("$.content[0].subject")
                .doesNotExist();
        client.post()
                .uri("/admin/failed-events/{id}/replays", id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldListOnlyTheEventsWithoutAWorkspaceToTheInstanceAdmin() {
        long id = dead(null, "installation");
        dead(workspace.getId(), "private-canary");

        CursorPageDTO<FailedEventDTO> page = client.get()
                .uri("/admin/failed-events?cursor={before}", id - 1)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<CursorPageDTO<FailedEventDTO>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(page).isNotNull();
        assertThat(page.nextCursor()).isNull();
        assertThat(page.content()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(id);
            assertThat(row.provider()).isEqualTo(IntegrationKind.GITHUB);
            assertThat(row.errorClass()).isEqualTo("com.example.Failure");
            assertThat(row.failedAt()).isAfterOrEqualTo(row.receivedAt());
            assertThat(row.replayedAt()).isNull();
        });
    }

    @Test
    void shouldReadRecordsForwardOnceWithACursor() {
        long first = dead(workspace.getId(), "a");
        long second = dead(workspace.getId(), "b");
        long third = dead(workspace.getId(), "c");

        var page = service.listWorkspace(workspace.getId(), null, 2);
        assertThat(page.content()).extracting(FailedEventDTO::id).containsExactly(first, second);
        var next = service.listWorkspace(workspace.getId(), page.nextCursor(), 2);
        assertThat(next.content()).extracting(FailedEventDTO::id).containsExactly(third);
        assertThat(next.nextCursor()).isNull();
    }

    @Test
    @WithAdminUser
    void shouldQueueAReplayedEventAgainWithItsPayloadAsItsFirstAttempt() {
        long id = dead(workspace.getId(), "replay");

        client.post()
                .uri("/workspaces/{slug}/failed-events/{id}/replays", slug, id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.replayedAt")
                .exists()
                .jsonPath("$.errorClass")
                .isEqualTo("com.example.Failure");

        var row = fixtureRows.queryForMap("SELECT state, attempt, payload FROM provider_event WHERE id = ?", id);
        assertThat(row.get("state")).isEqualTo("QUEUED");
        assertThat(row.get("attempt")).isEqualTo(0);
        assertThat(new String((byte[]) Objects.requireNonNull(row.get("payload")), StandardCharsets.UTF_8))
                .contains("replay");
        assertThat(service.listWorkspace(workspace.getId(), null, 100).content())
                .isEmpty();
        client.post()
                .uri("/workspaces/{slug}/failed-events/{id}/replays", slug, id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldKeepInstallationRowsSeparateAndAuditTheirReplay() {
        long id = dead(null, "installation");

        assertThat(service.listWorkspace(workspace.getId(), null, 100).content())
                .extracting(FailedEventDTO::id)
                .doesNotContain(id);
        client.post()
                .uri("/workspaces/{slug}/failed-events/{id}/replays", slug, id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.post()
                .uri("/admin/failed-events/{id}/replays", id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        Long actor = fixtureRows.queryForObject("SELECT replayed_by FROM provider_event WHERE id = ?", Long.class, id);
        assertThat(authEvents.findAll().stream()
                        .filter(event -> event.getEventType() == AuthEvent.EventType.INSTANCE_EVENT_REPLAYED
                                && ("{\"failedEventId\":" + id + "}").equals(event.getDetails()))
                        .toList())
                .singleElement()
                .satisfies(event -> assertThat(event.getAccountId()).isEqualTo(actor));
    }

    @Test
    @WithUser
    void shouldRejectMembersWhoAreNotWorkspaceAdministrators() {
        ensureMembership(workspace, persistUser("testuser"), WorkspaceRole.MEMBER);
        client.get()
                .uri("/admin/failed-events")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        client.get()
                .uri("/workspaces/{slug}/failed-events", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldClearTheReplayActorAndKeepTheEventWhenTheActorIsErased() {
        long id = dead(workspace.getId(), "privacy");
        client.post()
                .uri("/workspaces/{slug}/failed-events/{id}/replays", slug, id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        Long actor = Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT replayed_by FROM provider_event WHERE id = ?", Long.class, id));
        var scope = new PersonScope(actor, List.of(), List.of());
        var replays = store("provider_event_replay");

        var selected = replays.select(scope);
        assertThat(PersonDataBundles.records(replays, selected, scope))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("id").asLong()).isEqualTo(id);
                    assertThat(row.has("payload")).isFalse();
                });
        // The actor's replay names no one in its payload, so the content store selects nothing.
        assertThat(store("provider_event").select(scope).rows()).isEmpty();
        transactions.executeWithoutResult(
                status -> assertThat(replays.erase(selected, scope)).isEqualTo(1));
        assertThat(fixtureRows.queryForMap("SELECT state, replayed_by FROM provider_event WHERE id = ?", id))
                .containsEntry("state", "QUEUED")
                .containsEntry("replayed_by", null);
    }

    @Test
    void shouldEraseOnlyTheEventsThatNameThePersonsUserObject() {
        long provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        long named = dead(workspace.getId(), "x", "{\"sender\":{\"login\":\"erased\",\"id\":4711}}");
        long numberOnly = dead(workspace.getId(), "y", "{\"issue\":{\"number\":4711,\"id\":99}}");
        long otherUser = dead(workspace.getId(), "z", "{\"sender\":{\"login\":\"kept\",\"id\":47110}}");
        var scope = new PersonScope(null, List.of(new PersonIdentity(provider, "4711", null)), List.of());
        var events = store("provider_event");

        var selected = events.select(scope);
        transactions.executeWithoutResult(status -> events.erase(selected, scope));

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?, ?)",
                        Long.class,
                        named,
                        numberOnly,
                        otherUser))
                .containsExactlyInAnyOrder(numberOnly, otherUser);
    }

    @ParameterizedTest
    @ValueSource(strings = {"push", "tag_push.create", "tag_push.delete"})
    void shouldEraseGitLabPushEventsByTheSendersProviderIdentity(String fixture) throws Exception {
        long provider = Objects.requireNonNull(ensureGitLabProvider().getId());
        String payload =
                new ClassPathResource("gitlab/" + fixture + ".json").getContentAsString(StandardCharsets.UTF_8);
        long named = dead(workspace.getId(), fixture, payload, "gitlab");
        long otherUser = dead(workspace.getId(), "other-user", "{\"user_id\":900010}", "gitlab");
        long otherProvider = dead(workspace.getId(), "other-provider", payload);
        long otherSource = dead(workspace.getId(), "other-source", payload, "gitlab");
        fixtureRows.update(
                "UPDATE provider_event SET source_server_url = ? WHERE id = ?",
                "https://other.gitlab.example.test",
                otherSource);
        var scope = new PersonScope(null, List.of(new PersonIdentity(provider, "90001", null)), List.of());
        var events = store("provider_event");

        var selected = events.select(scope);
        transactions.executeWithoutResult(status -> events.erase(selected, scope));

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?, ?, ?)",
                        Long.class,
                        named,
                        otherUser,
                        otherProvider,
                        otherSource))
                .containsExactlyInAnyOrder(otherUser, otherProvider, otherSource);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"author_id", "assignee_id", "merge_user_id", "updated_by_id", "last_edited_by_id", "assignee_ids"
            })
    void shouldEraseGitLabEventsThatNameThePersonAsAnItemParticipant(String field) {
        long provider = Objects.requireNonNull(ensureGitLabProvider().getId());
        String value = field.equals("assignee_ids") ? "[90001]" : "90001";
        long named = dead(
                workspace.getId(),
                field,
                "{\"user\":{\"id\":2,\"username\":\"other\"},\"object_attributes\":{\"" + field + "\":" + value + "}}",
                "gitlab");
        long entityOnly =
                dead(workspace.getId(), "entity", "{\"object_attributes\":{\"id\":90001,\"iid\":90001}}", "gitlab");
        var scope = new PersonScope(null, List.of(new PersonIdentity(provider, "90001", null)), List.of());
        var events = store("provider_event");

        var selected = events.select(scope);
        transactions.executeWithoutResult(status -> events.erase(selected, scope));

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?)", Long.class, named, entityOnly))
                .containsExactly(entityOnly);
    }

    @Test
    void shouldEraseTheInstallationEventsThatNameThePerson() {
        long provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        long named = dead(null, "named", "{\"sender\":{\"login\":\"erased\",\"id\":4712}}");
        long otherUser = dead(null, "other", "{\"sender\":{\"login\":\"kept\",\"id\":47120}}");
        var scope = new PersonScope(null, List.of(new PersonIdentity(provider, "4712", null)), List.of());
        var events = store("provider_event");

        var selected = events.select(scope);
        transactions.executeWithoutResult(status -> events.erase(selected, scope));

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?)", Long.class, named, otherUser))
                .containsExactly(otherUser);
    }

    @UnboundEntryPoint
    @Test
    void shouldDeleteAnInstallationFailedEventAfterItsRetention() {
        long expired = dead(null, "expired");
        long kept = dead(null, "kept");
        fixtureRows.update(
                "UPDATE provider_event SET ended_at = now() - CAST(? AS interval) WHERE id = ?",
                properties.failedEventRetention().plus(Duration.ofDays(1)).toSeconds() + " seconds",
                expired);

        ScheduledLocks.free(jdbc, ProviderEventConsumer.class, "deleteEnded");
        consumer.deleteEnded();

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?)", Long.class, expired, kept))
                .containsExactly(kept);
    }

    private PersonDataContributor store(String name) {
        return privacy.contributors().stream()
                .filter(candidate -> candidate.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** A dead event of {@code workspaceId}, or an installation one, whose payload carries {@code marker}. */
    private long dead(@Nullable Long workspaceId, String marker) {
        return dead(workspaceId, marker, "{\"marker\":\"" + marker + "\"}");
    }

    private long dead(@Nullable Long workspaceId, String marker, String payload) {
        return dead(workspaceId, marker, payload, "github");
    }

    private long dead(@Nullable Long workspaceId, String marker, String payload, String provider) {
        String delivery = UUID.randomUUID().toString() + "-" + marker;
        store.store(List.of(new InboxArrivals.Arrival(
                workspaceId,
                IntegrationKind.fromName(provider.toUpperCase(Locale.ROOT)),
                workspaceId == null ? provider + ".?.?.installation" : provider + ".acme.repo.issues",
                delivery,
                false,
                ProviderEvents.from("https://" + provider + ".com"),
                payload.getBytes(StandardCharsets.UTF_8))));
        fixtureRows.update(
                "UPDATE provider_event SET state = 'DEAD', ended_at = now(), error_class = 'com.example.Failure' "
                        + "WHERE delivery_key = ?",
                delivery);
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM provider_event WHERE delivery_key = ?", Long.class, delivery));
    }
}
