package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.privacy.sync.ProviderEventPersonDataCatalog;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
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
    private PersonDataRows personRows;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WebTestClient client;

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

        assertThat(service.listWorkspace(workspace.getId(), false, null, 100).content())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.id()).isEqualTo(id);
                    assertThat(row.provider()).isEqualTo(IntegrationKind.GITHUB);
                    assertThat(row.errorClass()).isEqualTo("com.example.Failure");
                });
        assertThat(service.listWorkspace(other.getId(), false, null, 100).content())
                .isEmpty();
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
    }

    @Test
    void shouldReadRecordsForwardOnceWithACursor() {
        long first = dead(workspace.getId(), "a");
        long second = dead(workspace.getId(), "b");
        long third = dead(workspace.getId(), "c");

        var page = service.listWorkspace(workspace.getId(), false, null, 2);
        assertThat(page.content()).extracting(FailedEventDTO::id).containsExactly(first, second);
        var next = service.listWorkspace(workspace.getId(), false, page.nextCursor(), 2);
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
        assertThat(service.listWorkspace(workspace.getId(), false, null, 100).content())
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
    void shouldCloseAFailedEventWithAReasonAndOpenOrReplayItLater() {
        long id = dead(workspace.getId(), "close");

        client.put()
                .uri("/workspaces/{slug}/failed-events/{id}/closure", other.getWorkspaceSlug(), id)
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new CloseFailedEventDTO(FailedEventCloseReason.OUTDATED))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        close(id);
        assertThat(service.listWorkspace(workspace.getId(), false, null, 100).content())
                .isEmpty();
        assertThat(service.listWorkspace(workspace.getId(), true, null, 100).content())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.closeReason()).isEqualTo(FailedEventCloseReason.OUTDATED);
                    assertThat(row.closedAt()).isNotNull();
                    assertThat(row.closedBy()).isNotNull();
                });

        client.delete()
                .uri("/workspaces/{slug}/failed-events/{id}/closure", slug, id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.closeReason")
                .doesNotExist();
        assertThat(service.listWorkspace(workspace.getId(), false, null, 100).content())
                .extracting(FailedEventDTO::id)
                .containsExactly(id);

        close(id);
        client.post()
                .uri("/workspaces/{slug}/failed-events/{id}/replays", slug, id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(service.listWorkspace(workspace.getId(), true, null, 100).content())
                .isEmpty();
        client.put()
                .uri("/workspaces/{slug}/failed-events/{id}/closure", slug, id)
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new CloseFailedEventDTO(FailedEventCloseReason.HANDLED))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    private void close(long id) {
        client.put()
                .uri("/workspaces/{slug}/failed-events/{id}/closure", slug, id)
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new CloseFailedEventDTO(FailedEventCloseReason.OUTDATED))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    @WithUser
    void shouldRejectMembersWhoAreNotWorkspaceAdministrators() {
        ensureMembership(workspace, persistUser("testuser"), WorkspaceRole.MEMBER);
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

        var selected = select("provider_event_replay", scope);
        var exported = Objects.requireNonNull(
                transactions.execute(status -> personRows.export(store("provider_event_replay"), selected, scope)));
        assertThat(exported).singleElement().satisfies(row -> {
            assertThat(row.path("id").asLong()).isEqualTo(id);
            assertThat(row.has("payload")).isFalse();
        });
        // The actor's replay names no one in its payload, so the content store selects nothing.
        assertThat(select("provider_event", scope).rows()).isEmpty();
        transactions.executeWithoutResult(status ->
                assertThat(erase("provider_event_replay", selected, scope)).isEqualTo(1));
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

        var selected = select("provider_event", scope);
        transactions.executeWithoutResult(status -> erase("provider_event", selected, scope));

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
        String payload = new ClassPathResource("integrations/gitlab/" + fixture + ".json")
                .getContentAsString(StandardCharsets.UTF_8);
        long named = dead(workspace.getId(), fixture, payload, "gitlab");
        long otherUser = dead(workspace.getId(), "other-user", "{\"user_id\":900010}", "gitlab");
        long otherProvider = dead(workspace.getId(), "other-provider", payload);
        long otherSource = dead(workspace.getId(), "other-source", payload, "gitlab");
        String otherUrl = "https://other.gitlab.example.test";
        long otherServer = Objects.requireNonNull(fixtureSql
                .asCaller(gitProviderRepository)
                .save(new IdentityProvider(IdentityProviderType.GITLAB, otherUrl))
                .getId());
        fixtureRows.update(
                "UPDATE provider_event SET server_id = ?, source_server_url = ? WHERE id = ?",
                otherServer,
                otherUrl,
                otherSource);
        var scope = new PersonScope(null, List.of(new PersonIdentity(provider, "90001", null)), List.of());

        var selected = select("provider_event", scope);
        transactions.executeWithoutResult(status -> erase("provider_event", selected, scope));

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

        var selected = select("provider_event", scope);
        transactions.executeWithoutResult(status -> erase("provider_event", selected, scope));

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?)", Long.class, named, entityOnly))
                .containsExactly(entityOnly);
    }

    @Test
    void shouldEraseEventsThatNameThePersonAsSender() {
        long provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        long named = dead(workspace.getId(), "named", "{\"sender\":{\"login\":\"erased\",\"id\":4712}}");
        long otherUser = dead(workspace.getId(), "other", "{\"sender\":{\"login\":\"kept\",\"id\":47120}}");
        var scope = new PersonScope(null, List.of(new PersonIdentity(provider, "4712", null)), List.of());

        var selected = select("provider_event", scope);
        transactions.executeWithoutResult(status -> erase("provider_event", selected, scope));

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?)", Long.class, named, otherUser))
                .containsExactly(otherUser);
    }

    @UnboundEntryPoint
    @Test
    void shouldDeleteAFailedEventAfterItsRetention() {
        long expired = dead(workspace.getId(), "expired");
        long kept = dead(workspace.getId(), "kept");
        fixtureRows.update(
                "UPDATE provider_event SET ended_at = now() - CAST(? AS interval) WHERE id = ?",
                properties.failedEventRetention().plus(Duration.ofDays(1)).toSeconds() + " seconds",
                expired);

        fixtureSql.first().bind().run(consumer::deleteEnded);

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?)", Long.class, expired, kept))
                .containsExactly(kept);
    }

    private PersonDataCatalog.Store store(String name) {
        return Objects.requireNonNull(
                OwnedStores.of(personRows, privacy).stores().get(name));
    }

    private PersonDataSelection select(String store, PersonScope scope) {
        return Objects.requireNonNull(transactions.execute(status -> personRows.select(store(store), scope)));
    }

    private long erase(String store, PersonDataSelection selection, PersonScope scope) {
        var erased = OwnedStores.of(personRows, privacy).erase(new DataOwner.EraseRows(store, selection, scope));
        return ((DataOwner.Done) erased).count();
    }

    /** A dead event of {@code workspaceId}, whose payload carries {@code marker}. */
    private long dead(Long workspaceId, String marker) {
        return dead(workspaceId, marker, "{\"marker\":\"" + marker + "\"}");
    }

    private long dead(Long workspaceId, String marker, String payload) {
        return dead(workspaceId, marker, payload, "github");
    }

    private long dead(Long workspaceId, String marker, String payload, String provider) {
        String delivery = UUID.randomUUID().toString() + "-" + marker;
        // The receiver stores the server that it verified, and an erasure looks for the person of that server only.
        var server = "gitlab".equals(provider) ? ensureGitLabProvider() : ensureGitHubProvider();
        var arrival = new InboxArrivals.Arrival(
                workspaceId,
                IntegrationKind.fromName(provider.toUpperCase(Locale.ROOT)),
                provider + ".acme.repo.issues",
                delivery,
                false,
                ProviderEvents.from(Objects.requireNonNull(server.getId()), server.getServerUrl()),
                payload.getBytes(StandardCharsets.UTF_8));
        fixtureSql.first().bind().run(() -> store.store(List.of(arrival)));
        fixtureRows.update(
                "UPDATE provider_event SET state = 'DEAD', ended_at = now(), error_class = 'com.example.Failure' "
                        + "WHERE delivery_key = ?",
                delivery);
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM provider_event WHERE delivery_key = ?", Long.class, delivery));
    }
}
