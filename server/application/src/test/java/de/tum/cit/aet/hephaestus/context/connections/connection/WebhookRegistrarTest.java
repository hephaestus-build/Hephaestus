package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Creation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.NewWebhook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Plan;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What Connection does with the plan of any tool. {@link WebhookSetup} has one test for each real one. */
class WebhookRegistrarTest extends BaseUnitTest {
    private static final UUID REGISTRATION = UUID.randomUUID();
    private static final Hook ACCOUNT_WEBHOOK = new Hook(UUID.randomUUID(), null, "account-1", "hash");

    private final Tool tool = new Tool();
    private boolean providerChangesAllowed = true;
    private final WebhookRegistrarFixture connection = new WebhookRegistrarFixture(
            new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, "account", 5L),
            mock(ConnectionConfig.class),
            tool.resources(),
            changesWhen(() -> providerChangesAllowed));

    @BeforeEach
    void monitorThreeProjects() {
        connection.monitored.addAll(Set.of(1L, 2L, 3L));
    }

    @Test
    void shouldStoreEachWebhookThatJoinsTheRegistrationOnItsOwn() {
        connection.held = projects(REGISTRATION, 1L);
        tool.plan = projectsPlan(REGISTRATION, 2L, 3L);
        tool.answer = webhook -> Objects.equals(webhook.projectId(), 2L) ? created(webhook) : new Creation.Unknown();

        assertThat(connection.check(tool)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(storedProjects()).containsExactly(1L, 2L);
        assertThat(connection.held.registration()).isEqualTo(REGISTRATION);
        assertThat(connection.released).isEmpty();
        assertThat(connection.hasOpenRegistration())
                .as("a look at the provider can still find the third webhook")
                .isTrue();
        assertThat(connection.withoutWebhook).containsExactly(3L);
    }

    /** One webhook serves every project, so a part of the projects cannot replace it. */
    @Test
    void shouldKeepTheAccountWebhookAndRemoveTheNewOnesWhenTheThirdProjectIsRefused() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = projectsPlan(UUID.randomUUID(), 1L, 2L, 3L);
        tool.answer =
                webhook -> Objects.equals(webhook.projectId(), 3L) ? new Creation.NotCreated(true) : created(webhook);

        assertThat(connection.check(tool)).isEqualTo(Outcome.PARTLY_REFUSED);

        assertThat(connection.held).isEqualTo(ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK));
        assertThat(connection.released)
                .extracting(ProviderResource::resourceId)
                .containsExactly("webhook-1", "webhook-2");
        assertThat(connection.hasOpenRegistration()).isFalse();
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        assertThat(connection.withoutWebhook)
                .as("the webhook that serves every project is not confirmed")
                .isEmpty();
    }

    @Test
    void shouldReplaceTheAccountWebhookOnlyWhenEveryProjectHasItsOwn() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        UUID registration = UUID.randomUUID();
        tool.plan = projectsPlan(registration, 1L, 2L, 3L);
        tool.answer = webhook -> {
            assertThat(connection.held.single())
                    .as("it serves until the last one exists")
                    .isPresent();
            return created(webhook);
        };

        assertThat(connection.check(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.held.registration()).isEqualTo(registration);
        assertThat(storedProjects()).containsExactly(1L, 2L, 3L);
        assertThat(connection.released).extracting(ProviderResource::resourceId).containsExactly("account-1");
    }

    @Test
    void shouldAnnounceTheEndOfAGapWhenTheAccountWebhookReplacesAProjectWebhookThatDidNotDeliver() {
        connection.held = projects(REGISTRATION, 1L, 2L, 3L);
        Hook delivers = connection.held.projectHooks().getFirst();
        tool.inPlaceOfProjects = new Plan.Change(
                UUID.randomUUID(), Target.GROUP, List.of(webhook(null)), Set.of(delivers.id()), Set.of(), Map.of());

        assertThat(connection.checkAfterNewCredential(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.held.single()).isPresent();
        assertThat(connection.restored).isEqualTo(1);
    }

    @Test
    void shouldAnnounceNoEndOfAGapWhenTheAccountWebhookReplacesProjectWebhooksBeforeASync() {
        connection.held = projects(REGISTRATION, 1L, 2L, 3L);
        tool.inPlaceOfProjects = Plan.Change.of(Target.GROUP, webhook(null));

        assertThat(connection.checkBeforeASync(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.held.single()).isPresent();
        assertThat(connection.restored).isZero();
    }

    @Test
    void shouldTryTheAccountWebhookOnceMoreWhenTheConnectionChangedDuringItsCreation() {
        connection.held = projects(REGISTRATION, 1L, 2L, 3L);
        tool.inPlaceOfProjects = Plan.Change.of(Target.GROUP, webhook(null));
        tool.answer = webhook -> {
            if (tool.created.size() == 1) connection.credentialsGeneration++;
            return created(webhook);
        };

        assertThat(connection.checkAfterNewCredential(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.held.single()).isPresent();
        assertThat(tool.created).hasSize(2);
        assertThat(connection.released).hasSize(4);
    }

    @Test
    void shouldKeepTheProjectWebhooksWhenTheConnectionChangesDuringEachCreation() {
        connection.held = projects(REGISTRATION, 1L, 2L, 3L);
        WebhookSet before = connection.held;
        tool.inPlaceOfProjects = Plan.Change.of(Target.GROUP, webhook(null));
        tool.plan = Plan.Change.nothing(Target.PROJECT);
        tool.answer = webhook -> {
            connection.credentialsGeneration++;
            return created(webhook);
        };

        assertThat(connection.checkAfterNewCredential(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.held).isEqualTo(before);
        assertThat(tool.created).hasSize(2);
        assertThat(connection.released)
                .hasSize(2)
                .noneMatch(removed ->
                        before.hooks().stream().anyMatch(hook -> hook.nativeId().equals(removed.resourceId())));
    }

    /** A fault of Hephaestus after the request leaves the same question as a missing answer: does the webhook exist? */
    @Test
    void shouldLeaveTheRecordOpenWhenTheToolFailsInAnUnexpectedWay() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        tool.answer = webhook -> {
            throw new IllegalStateException("a fault");
        };

        assertThat(connection.check(tool)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(connection.hasOpenRegistration()).isTrue();
        assertThat(connection.held.single()).contains(ACCOUNT_WEBHOOK);
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
    }

    /** The webhook was confirmed before, so one missing answer says little. The second one shows a problem. */
    @Test
    void shouldShowAConfirmedWebhookAsAProblemOnlyAfterTheSecondMissingAnswer() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = null;

        assertThat(connection.readBack(tool)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(connection.held.single()).contains(ACCOUNT_WEBHOOK);
        assertThat(connection.problems).isEmpty();
        connection.pass(Duration.ofMinutes(5));
        assertThat(connection.isDue(tool)).isTrue();

        connection.check(tool);

        assertThat(connection.held.single()).contains(ACCOUNT_WEBHOOK);
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
    }

    /** In a rolling update, the server before the update can ask about a webhook that the new one just created. */
    @Test
    void shouldShowAWebhookOfANewerKeyAsAProblemOnlyAtTheSecondTry() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.current = false;
        tool.plan = new Plan.Keep(WebhookSetup.Reason.NEWER_KEY);

        assertThat(connection.check(tool)).isEqualTo(Outcome.LEFT_ALONE);
        assertThat(connection.problems).isEmpty();

        connection.check(tool);
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
    }

    @Test
    void shouldAskAgainAfterAGrowingWaitUntilTheWebhookIsConfirmed() {
        tool.plan = null;

        for (int minutes : List.of(5, 10, 20, 40, 60, 60)) {
            connection.check(tool);
            connection.restart();
            connection.pass(Duration.ofMinutes(minutes).minusSeconds(1));
            assertThat(connection.isDue(tool)).as("before %s minutes", minutes).isFalse();
            connection.pass(Duration.ofSeconds(1));
            assertThat(connection.isDue(tool)).as("after %s minutes", minutes).isTrue();
        }
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);

        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        assertThat(connection.check(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.problems).isEmpty();
        connection.pass(Duration.ofHours(2));
        assertThat(connection.isDue(tool)).isFalse();
    }

    @Test
    void shouldAskAgainAtOnceWithANewCredential() {
        tool.plan = null;
        connection.check(tool);
        assertThat(connection.isDueAgain(tool)).isFalse();

        connection.credentialsGeneration++;

        assertThat(connection.isDueAgain(tool)).isTrue();
    }

    /** A server of a release that kept the wait in memory left only the problem. */
    @Test
    void shouldAskAtOnceWithANewCredentialWhenTheConnectionShowsAProblemAndHasNoWait() {
        connection.problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);

        assertThat(connection.isDueAgain(tool)).isTrue();
    }

    @Test
    void shouldAskAtOnceWithANewCredentialWhenTheReceiverNoLongerAcceptsTheStoredWebhook() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        assertThat(connection.isDueAgain(tool)).isFalse();

        tool.current = false;

        assertThat(connection.isDueAgain(tool)).isTrue();
    }

    @Test
    void shouldLeaveTheFirstWebhookToTheStartOfTheConnection() {
        assertThat(connection.isDue(tool)).isTrue();
        assertThat(connection.isDueAgain(tool)).isFalse();
    }

    /** The connection shows the refused credential, so a second problem and more requests would help nobody. */
    @Test
    void shouldWaitForTheNewCredentialWhileTheToolRefusesTheStoredOne() {
        connection.problems.add(ConnectionProblemType.CREDENTIAL_REFUSED);
        tool.plan = null;

        connection.readBack(tool);

        assertThat(connection.problems).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        connection.pass(Duration.ofHours(6));
        assertThat(connection.isDue(tool)).isFalse();

        connection.problems.clear();
        connection.credentialsGeneration++;
        assertThat(connection.isDue(tool)).isTrue();
    }

    @Test
    void shouldAskAtTheToolWhetherAStoredWebhookExistsWhileItIsNotConfirmed() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = null;
        connection.check(tool);
        assertThat(tool.readBack).isFalse();

        connection.check(tool);

        assertThat(tool.readBack).isTrue();
    }

    @Test
    void shouldAnnounceTheEndOfAGapOnceAndOnlyWhenTheEarlierWebhookDidNotDeliver() {
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        connection.check(tool);
        assertThat(connection.restored).as("the first webhook of a connection").isZero();

        Hook first = connection.held.single().orElseThrow();
        tool.plan = new Plan.Change(
                UUID.randomUUID(), Target.GROUP, List.of(webhook(null)), Set.of(first.id()), Set.of(), Map.of());
        connection.check(tool);
        assertThat(connection.restored)
                .as("the earlier one delivered until now")
                .isZero();

        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        connection.check(tool);
        assertThat(connection.restored).as("the earlier one did not deliver").isEqualTo(1);

        tool.plan = Plan.Change.nothing(Target.GROUP);
        connection.readBack(tool);
        assertThat(connection.restored).isEqualTo(1);
    }

    /** The sync that follows reads what no webhook delivered, so a second one would read the same. */
    @Test
    void shouldAnnounceNoEndOfAGapWhenTheCallerStartsASync() {
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        connection.check(tool);

        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        assertThat(connection.checkBeforeASync(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.restored).isZero();
    }

    @Test
    void shouldAnnounceTheEndOfAGapWhenAnUnconfirmedWebhookIsConfirmedAgain() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = null;
        connection.check(tool);
        connection.check(tool);
        assertThat(connection.restored).isZero();

        tool.plan = Plan.Change.nothing(Target.GROUP);
        connection.check(tool);

        assertThat(connection.restored).isEqualTo(1);
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldAnnounceTheEndOfTheGapOfOneProjectWhileAnotherHasNoWebhook() {
        tool.plan = projectsPlan(REGISTRATION, 1L, 2L, 3L);
        tool.answer =
                webhook -> Objects.equals(webhook.projectId(), 1L) ? created(webhook) : new Creation.NotCreated(true);
        connection.check(tool);
        assertThat(connection.withoutWebhook).containsExactlyInAnyOrder(2L, 3L);
        assertThat(connection.restored).isZero();

        tool.plan = projectsPlan(REGISTRATION, 2L, 3L);
        tool.answer =
                webhook -> Objects.equals(webhook.projectId(), 2L) ? created(webhook) : new Creation.NotCreated(true);
        connection.check(tool);

        assertThat(connection.withoutWebhook).containsExactly(3L);
        assertThat(connection.restored).isEqualTo(1);
    }

    /** A refusal needs somebody who changes the token. After no answer, the next try can work. */
    @Test
    void shouldTellARefusalFromAMissingAnswer() {
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        tool.answer = webhook -> new Creation.NotCreated(false);
        connection.check(tool);
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        assertThat(connection.refused).as("a limit of the provider").isFalse();

        tool.answer = webhook -> new Creation.NotCreated(true);
        connection.check(tool);
        assertThat(connection.refused).as("the creation").isTrue();

        tool.plan = null;
        connection.check(tool);
        assertThat(connection.refused).as("no comparison").isFalse();

        tool.plan = new Plan.Keep(WebhookSetup.Reason.REFUSED);
        connection.check(tool);
        assertThat(connection.refused).as("the comparison").isTrue();
    }

    @Test
    void shouldTellTheRefusalOfOneProjectFromAMissingAnswerAboutAnother() {
        connection.held = projects(REGISTRATION, 1L);
        tool.plan = projectsPlan(REGISTRATION, 2L, 3L);
        tool.answer = webhook -> new Creation.NotCreated(false);
        connection.check(tool);
        assertThat(connection.withoutWebhook).containsExactlyInAnyOrder(2L, 3L);
        assertThat(connection.refused).isFalse();

        tool.answer = webhook -> new Creation.NotCreated(Objects.equals(webhook.projectId(), 2L));
        connection.check(tool);
        assertThat(connection.withoutWebhook).containsExactlyInAnyOrder(2L, 3L);
        assertThat(connection.refused).isTrue();
    }

    /** The next check finds the new webhook of the first project in order, so it cannot announce that gap. */
    @Test
    void shouldAnnounceTheEndOfTheGapOfOneProjectWhenTheConnectionChangesBeforeTheNextWebhook() {
        connection.held = projects(REGISTRATION, 1L, 2L, 3L);
        tool.plan = projectsPlan(REGISTRATION, Set.of(3L), 1L, 2L);
        tool.answer = webhook -> {
            if (Objects.equals(webhook.projectId(), 2L)) {
                connection.credentialsGeneration++;
                tool.plan = projectsPlan(REGISTRATION, Set.of(1L, 3L), 2L);
            }
            return created(webhook);
        };

        assertThat(connection.readBack(tool)).isEqualTo(Outcome.SUPERSEDED);

        assertThat(connection.restored).isEqualTo(1);
        assertThat(connection.released)
                .extracting(ProviderResource::resourceId)
                .containsExactly("stored-1", "webhook-2", "webhook-2");
    }

    @Test
    void shouldAnnounceTheEndOfTheGapOfOneProjectWhenTheCheckMayCreateNoOtherWebhook() {
        connection.held = projects(REGISTRATION, 1L, 2L, 3L);
        tool.plan = projectsPlan(REGISTRATION, Set.of(3L), 1L, 2L);
        tool.answer = webhook -> {
            providerChangesAllowed = false;
            return created(webhook);
        };

        assertThat(connection.readBack(tool)).isEqualTo(Outcome.PUBLIC_ADDRESS_NOT_CONFIRMED);

        assertThat(connection.restored).isEqualTo(1);
    }

    @Test
    void shouldAnnounceNoEndOfAGapWhenTheConnectionChangesBeforeTheFirstNewWebhookIsStored() {
        connection.held = projects(REGISTRATION, 1L, 2L, 3L);
        tool.plan = projectsPlan(REGISTRATION, Set.of(3L), 1L, 2L);
        tool.answer = webhook -> {
            connection.credentialsGeneration++;
            return created(webhook);
        };

        assertThat(connection.readBack(tool)).isEqualTo(Outcome.SUPERSEDED);

        assertThat(connection.restored).isZero();
    }

    @Test
    void shouldReportNothingAboutTheNextStartWhenTheConnectionChangedDuringTheComparison() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = new Plan.Keep(WebhookSetup.Reason.REFUSED);
        tool.beforePlan = () -> connection.credentialsGeneration++;

        connection.check(tool);
        assertThat(connection.problems).isEmpty();

        tool.beforePlan = () -> {};
        connection.check(tool);
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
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
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        tool.answer = webhook -> {
            connection.credentialsGeneration++;
            return created(webhook);
        };

        assertThat(connection.check(tool)).isEqualTo(Outcome.SUPERSEDED);

        assertThat(connection.held.single()).contains(ACCOUNT_WEBHOOK);
        assertThat(connection.released)
                .extracting(ProviderResource::resourceId)
                .containsExactly("webhook-1", "webhook-1");
    }

    @Test
    void shouldCreateTheWebhookAgainAtOnceWhenTheConnectionChangedDuringTheFirstCreation() {
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        tool.answer = webhook -> {
            if (tool.created.size() == 1) connection.credentialsGeneration++;
            return new Creation.Created("account-" + tool.created.size());
        };

        assertThat(connection.check(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.held.single()).map(Hook::nativeId).contains("account-2");
        assertThat(connection.released).extracting(ProviderResource::resourceId).containsExactly("account-1");
        assertThat(connection.isDue(tool)).isFalse();
        assertThat(connection.problems).isEmpty();
    }

    /** What changed the connection asks nothing about its webhooks, and the stored one looks complete. */
    @Test
    void shouldAskAgainWhenAnotherChangeStoppedTheCheck() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = Plan.Change.of(Target.GROUP, webhook(null));
        tool.answer = webhook -> {
            connection.held = ConnectionWebhookFixtures.group(
                    REGISTRATION, new Hook(UUID.randomUUID(), null, "account-2", "hash"));
            return created(webhook);
        };

        assertThat(connection.readBack(tool)).isEqualTo(Outcome.SUPERSEDED);
        assertThat(connection.isDue(tool)).isFalse();
        connection.pass(Duration.ofMinutes(5));

        assertThat(connection.isDue(tool)).isTrue();
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldRecordTheOwnershipInTheCheckThatEndsTheProblemOfAnotherAddress() {
        var unknown = new Hook(UUID.randomUUID(), null, "account-1", null);
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, unknown);
        connection.problems.add(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        tool.plan = new Plan.Change(
                REGISTRATION, Target.GROUP, List.of(), Set.of(unknown.id()), Set.of(), Map.of(unknown.id(), "hash"));

        assertThat(connection.check(tool)).isEqualTo(Outcome.COMPLETE);

        assertThat(connection.held.hooks()).extracting(Hook::ownershipHash).containsExactly("hash");
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldShowAWebhookAtAnotherAddressUntilTheComparisonNoLongerFindsIt() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        tool.plan = new Plan.Keep(WebhookSetup.Reason.OTHER_PUBLIC_ADDRESS);

        assertThat(connection.check(tool)).isEqualTo(Outcome.LEFT_ALONE);
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        assertThat(connection.isDue(tool)).isFalse();

        tool.plan = Plan.Change.nothing(Target.GROUP);
        assertThat(connection.readBack(tool)).isEqualTo(Outcome.COMPLETE);
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldMissAWebhookThatNoLongerPostsToItsPresentAddress() {
        connection.held = ConnectionWebhookFixtures.group(REGISTRATION, ACCOUNT_WEBHOOK);
        assertThat(connection.isDue(tool)).isFalse();

        tool.current = false;
        assertThat(connection.isDue(tool)).isTrue();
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

        assertThat(connection.isDue(tool)).isFalse();
        assertThat(connection.check(tool)).isEqualTo(Outcome.NOT_USABLE);

        assertThat(tool.compared).isZero();
        verifyNoInteractions(connection.registrations);
    }

    @Test
    void shouldAskNothingWhileTheWorkspaceIsSuspended() {
        connection.workspaceActive = false;

        assertThat(connection.isDue(tool)).isFalse();
        assertThat(connection.isDueAgain(tool)).isFalse();
        assertThat(connection.check(tool)).isEqualTo(Outcome.NOT_USABLE);

        assertThat(tool.compared).isZero();
        assertThat(connection.problems).isEmpty();
    }

    private List<Long> storedProjects() {
        return connection.held.projectHooks().stream()
                .map(webhook -> Objects.requireNonNull(webhook.projectId()))
                .toList();
    }

    private static WebhookSet projects(UUID registration, Long... projectIds) {
        return ConnectionWebhookFixtures.projects(
                registration,
                Stream.of(projectIds)
                        .map(id -> new Hook(UUID.randomUUID(), id, "stored-" + id, "hash"))
                        .toList());
    }

    /** The plan of new webhooks beside the stored ones of projects, which all deliver. */
    private Plan projectsPlan(UUID registration, Long... create) {
        return projectsPlan(registration, Set.copyOf(storedProjects()), create);
    }

    private Plan projectsPlan(UUID registration, Set<Long> delivering, Long... create) {
        return new Plan.Change(
                registration,
                Target.PROJECT,
                Stream.of(create).map(WebhookRegistrarTest::webhook).toList(),
                connection.held.projectHooks().stream()
                        .filter(webhook -> delivering.contains(webhook.projectId()))
                        .map(Hook::id)
                        .collect(Collectors.toSet()),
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
        private Plan.@Nullable Change inPlaceOfProjects;
        private Answer answer = WebhookRegistrarTest::created;
        private Runnable beforePlan = () -> {};
        private boolean current = true;
        private int compared;
        private boolean readBack;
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
            this.readBack = readBack;
            beforePlan.run();
            if (plan == null) throw new IllegalStateException("no answer");
            return plan;
        }

        @Override
        public Optional<Plan.Change> inPlaceOfProjectWebhooks(Binding binding) {
            return Optional.ofNullable(inPlaceOfProjects);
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
                return new ProviderResource(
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
