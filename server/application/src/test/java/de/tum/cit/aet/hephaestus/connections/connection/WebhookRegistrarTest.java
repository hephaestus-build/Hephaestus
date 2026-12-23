package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.HeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup.Creation;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup.NewWebhook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup.Plan;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What Connection does with the plan of any tool. {@link WebhookSetup} has one test for each real one. */
class WebhookRegistrarTest extends BaseUnitTest {
    private static final UUID REGISTRATION = UUID.randomUUID();
    private static final Hook ACCOUNT_WEBHOOK = new Hook(UUID.randomUUID(), null, "account-1", "hash");

    private final Tool tool = new Tool();
    private final WebhookRegistrarFixture connection = new WebhookRegistrarFixture(
            new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, "account", 5L),
            mock(ConnectionConfig.class),
            tool.resources(),
            () -> true);

    @BeforeEach
    void monitorThreeProjects() {
        connection.monitored.addAll(Set.of(1L, 2L, 3L));
    }

    @Test
    void shouldStoreEachWebhookThatJoinsTheRegistrationOnItsOwn() {
        connection.held = projects(REGISTRATION, 1L);
        tool.plan = projectsPlan(REGISTRATION, Set.of(1L), 2L, 3L);
        tool.answer = webhook -> webhook.projectId() == 2L ? created(webhook) : new Creation.Unknown();

        assertThat(connection.check(tool)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(storedProjects()).containsExactly(1L, 2L);
        assertThat(connection.held.registration()).isEqualTo(REGISTRATION);
        assertThat(connection.released).isEmpty();
        assertThat(connection.hasOpenRegistration())
                .as("a look at the provider can still find the third webhook")
                .isTrue();
    }

    /** One webhook serves every project, so a part of the projects cannot replace it. */
    @Test
    void shouldKeepTheAccountWebhookAndRemoveTheNewOnesWhenTheThirdProjectIsRefused() {
        connection.held = WebhookSet.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = projectsPlan(UUID.randomUUID(), Set.of(), 1L, 2L, 3L);
        tool.answer = webhook -> webhook.projectId() == 3L ? new Creation.NotCreated(true) : created(webhook);

        assertThat(connection.check(tool)).isEqualTo(Outcome.PARTLY_REFUSED);

        assertThat(connection.held).isEqualTo(WebhookSet.group(REGISTRATION, ACCOUNT_WEBHOOK));
        assertThat(connection.released).extracting(Resource::resourceId).containsExactly("webhook-1", "webhook-2");
        assertThat(connection.hasOpenRegistration()).isFalse();
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        assertThat(connection.withoutWebhook).containsExactly(3L);
    }

    @Test
    void shouldReplaceTheAccountWebhookOnlyWhenEveryProjectHasItsOwn() {
        connection.held = WebhookSet.group(REGISTRATION, ACCOUNT_WEBHOOK);
        UUID registration = UUID.randomUUID();
        tool.plan = projectsPlan(registration, Set.of(), 1L, 2L, 3L);
        tool.answer = webhook -> {
            assertThat(connection.held.single())
                    .as("it serves until the last one exists")
                    .isPresent();
            return created(webhook);
        };

        assertThat(connection.check(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.held.registration()).isEqualTo(registration);
        assertThat(storedProjects()).containsExactly(1L, 2L, 3L);
        assertThat(connection.released).extracting(Resource::resourceId).containsExactly("account-1");
    }

    /** A fault of Hephaestus after the request leaves the same question as a missing answer: does the webhook exist? */
    @Test
    void shouldLeaveTheRecordOpenWhenTheToolFailsInAnUnexpectedWay() {
        connection.held = WebhookSet.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        tool.answer = webhook -> {
            throw new IllegalStateException("a fault");
        };

        assertThat(connection.check(tool)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(connection.hasOpenRegistration()).isTrue();
        assertThat(connection.held.single()).contains(ACCOUNT_WEBHOOK);
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldChangeNothingAndShowNoProblemWhenTheToolCannotCompare() {
        connection.held = WebhookSet.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = null;

        assertThat(connection.readBack(tool)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(connection.held.single()).contains(ACCOUNT_WEBHOOK);
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldCreateNothingWhenTheConnectionChangedDuringTheComparison() {
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        tool.beforePlan = () -> connection.credentialsGeneration++;

        assertThat(connection.check(tool)).isEqualTo(Outcome.SUPERSEDED);

        assertThat(tool.created).isEmpty();
        assertThat(connection.held).isEqualTo(WebhookSet.NONE);
    }

    @Test
    void shouldRemoveTheNewWebhookWhenTheConnectionChangedDuringTheCreation() {
        connection.held = WebhookSet.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        tool.answer = webhook -> {
            connection.credentialsGeneration++;
            return created(webhook);
        };

        assertThat(connection.check(tool)).isEqualTo(Outcome.SUPERSEDED);

        assertThat(connection.held.single()).contains(ACCOUNT_WEBHOOK);
        assertThat(connection.released).extracting(Resource::resourceId).containsExactly("webhook-1");
    }

    @Test
    void shouldShowAWebhookAtAnotherAddressUntilTheComparisonNoLongerFindsIt() {
        connection.held = WebhookSet.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = new Plan.Keep(WebhookSetup.Reason.OTHER_PUBLIC_ADDRESS);

        assertThat(connection.check(tool)).isEqualTo(Outcome.LEFT_ALONE);
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        assertThat(connection.isMissing(tool)).isFalse();

        tool.plan = Plan.Change.nothing(Target.GROUP);
        assertThat(connection.readBack(tool)).isEqualTo(Outcome.COMPLETE);
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldMissAWebhookThatNoLongerPostsToItsPresentAddress() {
        connection.held = WebhookSet.group(REGISTRATION, ACCOUNT_WEBHOOK);
        assertThat(connection.isMissing(tool)).isFalse();

        tool.current = false;
        assertThat(connection.isMissing(tool)).isTrue();
    }

    @Test
    void shouldLeaveTheWebhooksToTheCheckThatHoldsTheConnection() {
        ClusterLock busy = mock();
        when(busy.call(any(), any(), any())).thenReturn(Optional.empty());
        connection.locks = busy;

        assertThat(connection.check(tool)).isEqualTo(Outcome.IN_PROGRESS);

        assertThat(tool.compared).isZero();
    }

    @Test
    void shouldAskNothingWithoutAnActiveConnection() {
        connection.config = null;

        assertThat(connection.isMissing(tool)).isFalse();
        assertThat(connection.check(tool)).isEqualTo(Outcome.NOT_USABLE);

        assertThat(tool.compared).isZero();
        verifyNoInteractions(connection.registrations);
    }

    private List<Long> storedProjects() {
        return connection.held.projectHooks().stream()
                .map(webhook -> Objects.requireNonNull(webhook.projectId()))
                .toList();
    }

    private static WebhookSet projects(UUID registration, Long... projectIds) {
        return WebhookSet.projects(
                registration,
                Stream.of(projectIds)
                        .map(id -> new Hook(UUID.randomUUID(), id, "stored-" + id, "hash"))
                        .toList());
    }

    private static Plan projectsPlan(UUID registration, Set<Long> delivering, Long... create) {
        return new Plan.Change(
                registration,
                Target.PROJECT,
                Stream.of(create).map(WebhookRegistrarTest::webhook).toList(),
                delivering,
                Set.of(),
                Map.of());
    }

    private static NewWebhook webhook(@Nullable Long projectId) {
        UUID id = UUID.randomUUID();
        return new NewWebhook(id, projectId, "https://hephaestus.example.test/" + id, "secret", null);
    }

    private static Creation created(NewWebhook webhook) {
        return new Creation.Created("webhook-" + Objects.requireNonNullElse(webhook.projectId(), 1L));
    }

    private interface Answer {
        Creation to(NewWebhook webhook);
    }

    private static final class Tool implements WebhookSetup {
        private @Nullable Plan plan;
        private Answer answer = WebhookRegistrarTest::created;
        private Runnable beforePlan = () -> {};
        private boolean current = true;
        private int compared;
        private final List<NewWebhook> created = new ArrayList<>();

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITLAB;
        }

        @Override
        public boolean isConfigured() {
            return true;
        }

        @Override
        public boolean isCurrent(Binding binding, Hook webhook) {
            return current;
        }

        @Override
        public Plan plan(Binding binding, boolean readBack) {
            compared++;
            beforePlan.run();
            if (plan == null) throw new IllegalStateException("no answer");
            return plan;
        }

        @Override
        public Creation create(Binding binding, NewWebhook webhook) {
            created.add(webhook);
            return answer.to(webhook);
        }

        private HeldResources resources() {
            HeldResources resources = mock();
            when(resources.hook(any(), any(), any())).thenAnswer(call -> {
                Hook webhook = call.getArgument(2);
                return new Resource(
                        kind(),
                        "https://tool.example.test",
                        webhook.projectId() == null ? ResourceType.GROUP_HOOK : ResourceType.PROJECT_HOOK,
                        webhook.projectId() == null
                                ? "account"
                                : webhook.projectId().toString(),
                        webhook.nativeId(),
                        webhook.ownershipHash());
            });
            return resources;
        }
    }
}
