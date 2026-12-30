package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationOwnerRepository;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationRepository;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;

/**
 * Which provider resources count as the same thing, which of them an adoption locks, and which credential may remove
 * one. A wrong answer removes what a live connection uses, so the tables name every pair and not only one of each kind.
 */
class ProviderResourcePairsTest extends BaseUnitTest {
    private static final String TOKEN = "xoxb-stored";
    private static final String PRINT = SlackHeldResources.tokenFingerprint(TOKEN);
    private static final String OTHER_PRINT = SlackHeldResources.tokenFingerprint("xoxb-other");

    /** Written out, because stored rows hold this value. */
    private static final String GITLAB_PRINT =
            ProviderResource.fingerprint("hephaestus/gitlab-access-token/v1" + TOKEN);

    private static final Map<String, ProviderResource> RESOURCES = resources();

    /** By owned resource, each other resource that is the same thing. A resource is always the same as itself. */
    private static final Map<String, Set<String>> SAME = Map.ofEntries(
            // An installation whose App is not known (*) is the installation of each App with that ID.
            Map.entry("github 77 1", Set.of("github * 1")),
            Map.entry("github 78 1", Set.of("github * 1")),
            Map.entry("github - 1", Set.of("github * 1")),
            Map.entry("github * 1", Set.of("github 77 1", "github 78 1", "github - 1")),
            // A bot user whose ID is not known is every bot user of its team, and holds every token of the team.
            Map.entry(
                    "slack user T *",
                    Set.of(
                            "slack user T U1",
                            "slack user T U2",
                            "slack token T/U1 a",
                            "slack token T/U1 b",
                            "slack token T/U2 a",
                            "slack token T/* a")),
            Map.entry(
                    "slack user T U1",
                    Set.of("slack user T *", "slack token T/U1 a", "slack token T/U1 b", "slack token T/* a")),
            Map.entry("slack user T U2", Set.of("slack user T *", "slack token T/U2 a", "slack token T/* a")),
            Map.entry("slack user T1 U1", Set.of("slack token T1/U1 b")),
            // One token is one thing, whatever the row knows about its team and bot user.
            Map.entry("slack token T/U1 a", Set.of("slack token T/U2 a", "slack token T/* a", "slack token - a")),
            Map.entry("slack token T/U2 a", Set.of("slack token T/U1 a", "slack token T/* a", "slack token - a")),
            Map.entry("slack token T/* a", Set.of("slack token T/U1 a", "slack token T/U2 a", "slack token - a")),
            Map.entry("slack token - a", Set.of("slack token T/U1 a", "slack token T/U2 a", "slack token T/* a")),
            Map.entry("slack token T/U1 b", Set.of("slack token T1/U1 b")),
            Map.entry("slack token T1/U1 b", Set.of("slack token T/U1 b")));

    private final ProviderResourceOperationRepository rows = mock(ProviderResourceOperationRepository.class);
    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final CredentialReader credentials = mock(CredentialReader.class);
    private final ConnectionResources resources =
            ConnectionResourcesFixture.resources(connections, mock(ConnectionWebhooks.class), credentials);

    @Test
    void shouldTellTheSameProviderResourceFromAnother() {
        var found = new ArrayList<String>();
        var expected = new ArrayList<String>();
        RESOURCES.forEach((owned, ownedResource) -> RESOURCES.forEach((target, targetResource) -> {
            String pair = owned + " holds " + target;
            if (resources.overlaps(ownedResource, targetResource)) found.add(pair);
            if (owned.equals(target) || SAME.getOrDefault(owned, Set.of()).contains(target)) expected.add(pair);
        }));
        assertThat(found).containsExactlyElementsOf(expected);
    }

    @ParameterizedTest
    @MethodSource("adoptions")
    void shouldLockEachIdentityThatAnAdoptionCanMeet(
            IntegrationKind kind,
            ConnectionConfig config,
            @Nullable CredentialBundle credential,
            List<ProviderResource> locked) {
        var taken = new ArrayList<String>();
        when(rows.lockIdentity(anyString())).thenAnswer(call -> taken.add(call.getArgument(0)));

        new ProviderResourceAdoption(
                        connections,
                        resources,
                        new ProviderResourceOperations(
                                rows,
                                mock(ProviderResourceOperationOwnerRepository.class),
                                new StaticListableBeanFactory().getBeanProvider(ProviderResourceAdapter.class),
                                mock(ApplicationEventPublisher.class),
                                Clock.systemUTC()),
                        mock(WorkspaceSummaryQuery.class))
                .requireAdoptable(new ConnectionTarget(kind, 7L, null), config, credential);

        assertThat(taken)
                .containsExactlyInAnyOrderElementsOf(
                        locked.stream().map(ProviderResource::identity).toList());
    }

    static List<Arguments> adoptions() {
        return List.of(
                Arguments.of(
                        IntegrationKind.GITHUB,
                        new GitHubAppConfig(1L, 77L, null),
                        null,
                        named("github 77 1", "github * 1")),
                Arguments.of(IntegrationKind.GITHUB, new GitHubAppConfig(1L, null, null), null, named("github * 1")),
                Arguments.of(IntegrationKind.GITHUB, new GitHubAppConfig(null, 77L, null), null, List.of()),
                Arguments.of(
                        IntegrationKind.GITHUB, new GitHubPatConfig(null), new BearerToken(TOKEN, null), List.of()),
                Arguments.of(
                        IntegrationKind.SLACK,
                        new SlackConfig("T", "U1", PRINT, "Team", null),
                        null,
                        named("slack user T U1", "slack user T *", "slack token T/U1 a", "slack token T/* a")),
                Arguments.of(
                        IntegrationKind.SLACK,
                        new SlackConfig("T", null, PRINT, "Team", null),
                        null,
                        named("slack user T *", "slack token T/* a")),
                // The credential is newer than the fingerprint beside it.
                Arguments.of(
                        IntegrationKind.SLACK,
                        new SlackConfig("T", "U1", OTHER_PRINT, "Team", null),
                        new BearerToken(TOKEN, null),
                        named("slack user T U1", "slack user T *", "slack token T/U1 a", "slack token T/* a")),
                Arguments.of(
                        IntegrationKind.SLACK,
                        new SlackConfig("T", "U1", null, "Team", null),
                        null,
                        named("slack user T U1", "slack user T *")),
                Arguments.of(
                        IntegrationKind.SLACK,
                        new SlackConfig(null, null, null),
                        new BearerToken(TOKEN, null),
                        List.of()),
                Arguments.of(IntegrationKind.GITLAB, gitlab(9L), null, List.of()),
                Arguments.of(IntegrationKind.GITLAB, gitlab(9L), new BearerToken(TOKEN, null), named("gitlab token a")),
                Arguments.of(
                        IntegrationKind.OUTLINE,
                        new OutlineConfig("https://outline.example.test", null),
                        null,
                        List.of()));
    }

    @ParameterizedTest
    @MethodSource("hooks")
    void shouldNameTheHooksThatAConnectionStores(
            IntegrationKind kind, ConnectionConfig config, WebhookSet stored, List<ProviderResource> expected) {
        assertThat(resources.hookResources(kind, config, stored))
                .extracting(ProviderResource::identity)
                .containsExactlyElementsOf(
                        expected.stream().map(ProviderResource::identity).toList());
    }

    static List<Arguments> hooks() {
        return List.of(
                Arguments.of(
                        IntegrationKind.GITLAB,
                        gitlab(9L),
                        ConnectionWebhookFixtures.groupHook(5L, null),
                        named("gitlab group 9 5")),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        gitlab(9L),
                        ConnectionWebhookFixtures.projectHooks("hash", new long[] {7L}, new long[] {5L}),
                        named("gitlab project 9/7 5")),
                Arguments.of(
                        IntegrationKind.OUTLINE,
                        new OutlineConfig("https://outline.example.test", null),
                        ConnectionWebhookFixtures.subscription("s1", "key/route"),
                        named("outline s1")));
    }

    @ParameterizedTest
    @MethodSource("removals")
    void shouldOfferACredentialOnlyForAResourceOfItsConnection(
            String target, ConnectionConfig config, String token, boolean permitted) {
        ProviderResource resource = resource(target);
        var owner = new Connection(7L, resource.kind(), config);
        when(connections.findByIdAndWorkspaceId(5L, 7L)).thenReturn(Optional.of(owner));
        var credential = new BearerToken(token, null);
        lenient().when(credentials.retainedForRemoval(owner)).thenReturn(Optional.of(credential));

        assertThat(resources.removalCredential(
                        resource, List.of(new WorkspaceConnectionRef(resource.kind(), 7L, null, 5L))))
                .isEqualTo(permitted ? Optional.of(credential) : Optional.empty());
    }

    static List<Arguments> removals() {
        var slack = new SlackConfig("T", "U1", PRINT, "Team", null);
        var slackWithoutPrint = new SlackConfig("T", null, null, "Team", null);
        var outline = new OutlineConfig("https://outline.example.test/", null);
        return List.of(
                // The App itself removes an installation, so no stored credential belongs to it.
                Arguments.of("github 77 1", new GitHubAppConfig(1L, 77L, null), TOKEN, false),
                Arguments.of("github 77 1", new GitHubPatConfig(null), TOKEN, false),
                Arguments.of("gitlab group 9 5", gitlab(9L), TOKEN, true),
                Arguments.of("gitlab project 9/7 5", gitlab(9L), TOKEN, true),
                Arguments.of("gitlab group 9 5", gitlab(99L), TOKEN, false),
                Arguments.of("gitlab project 99/7 5", gitlab(9L), TOKEN, false),
                Arguments.of("gitlab project 9/7 5", gitlab(7L), TOKEN, false),
                Arguments.of("gitlab group * 5", gitlab(9L), TOKEN, false),
                Arguments.of("gitlab group - 5", gitlab(9L), TOKEN, false),
                Arguments.of("gitlab elsewhere 9 5", gitlab(9L), TOKEN, false),
                Arguments.of("gitlab token a", gitlab(9L), TOKEN, true),
                Arguments.of("gitlab token b", gitlab(9L), TOKEN, false),
                Arguments.of("gitlab elsewhere token a", gitlab(9L), TOKEN, false),
                Arguments.of("outline s1", outline, TOKEN, true),
                Arguments.of("outline elsewhere s1", outline, TOKEN, false),
                Arguments.of("slack token T/U1 a", slack, TOKEN, true),
                Arguments.of("slack token T/* a", slack, TOKEN, true),
                Arguments.of("slack token - a", slackWithoutPrint, TOKEN, true),
                Arguments.of("slack token T/U1 b", slack, TOKEN, false),
                Arguments.of("slack token T/U1 b", slackWithoutPrint, TOKEN, false),
                // The configuration names the token of the resource, but another token is stored.
                Arguments.of("slack token T/U1 a", slack, "xoxb-other", false),
                Arguments.of("slack user T U1", slack, TOKEN, false),
                Arguments.of("slack user T *", slackWithoutPrint, TOKEN, false));
    }

    private static GitLabConfig gitlab(long group) {
        return new GitLabConfig("https://gitlab.example.test", group, null);
    }

    private static ProviderResource resource(String name) {
        return Optional.ofNullable(RESOURCES.get(name)).orElseThrow();
    }

    private static List<ProviderResource> named(String... names) {
        return Arrays.stream(names).map(ProviderResourcePairsTest::resource).toList();
    }

    /** By name: the provider, the type, the parent ({@code -} for a missing one) and the ID. */
    private static Map<String, ProviderResource> resources() {
        var all = new LinkedHashMap<String, ProviderResource>();
        String github = "https://github.com";
        all.put("github 77 1", github(github, "77", "1"));
        all.put("github 78 1", github(github, "78", "1"));
        all.put("github * 1", github(github, "*", "1"));
        all.put("github - 1", github(github, "", "1"));
        all.put("github 77 2", github(github, "77", "2"));
        all.put("github elsewhere * 1", github("https://github.example.test", "*", "1"));
        String gitlab = "https://gitlab.example.test";
        all.put("gitlab group 9 5", gitlab(gitlab, ResourceType.GROUP_HOOK, "9", "5"));
        all.put("gitlab group * 5", gitlab(gitlab, ResourceType.GROUP_HOOK, "*", "5"));
        all.put("gitlab group - 5", gitlab(gitlab, ResourceType.GROUP_HOOK, "", "5"));
        all.put("gitlab project 9/7 5", gitlab(gitlab, ResourceType.PROJECT_HOOK, "9/7", "5"));
        all.put("gitlab project 9/8 5", gitlab(gitlab, ResourceType.PROJECT_HOOK, "9/8", "5"));
        all.put("gitlab project 9/* 5", gitlab(gitlab, ResourceType.PROJECT_HOOK, "9/*", "5"));
        all.put("gitlab project 99/7 5", gitlab(gitlab, ResourceType.PROJECT_HOOK, "99/7", "5"));
        all.put("gitlab elsewhere 9 5", gitlab("https://other.example.test", ResourceType.GROUP_HOOK, "9", "5"));
        all.put("gitlab token a", gitlab(gitlab, ResourceType.BOT_TOKEN, "", GITLAB_PRINT));
        all.put("gitlab token b", gitlab(gitlab, ResourceType.BOT_TOKEN, "", OTHER_PRINT));
        all.put(
                "gitlab elsewhere token a",
                gitlab("https://other.example.test", ResourceType.BOT_TOKEN, "", GITLAB_PRINT));
        all.put("slack user T U1", slack(ResourceType.BOT_USER, "T", "U1"));
        all.put("slack user T U2", slack(ResourceType.BOT_USER, "T", "U2"));
        all.put("slack user T *", slack(ResourceType.BOT_USER, "T", "*"));
        all.put("slack user T1 U1", slack(ResourceType.BOT_USER, "T1", "U1"));
        all.put("slack token T/U1 a", slack(ResourceType.BOT_TOKEN, "T/U1", PRINT));
        all.put("slack token T/U2 a", slack(ResourceType.BOT_TOKEN, "T/U2", PRINT));
        all.put("slack token T/* a", slack(ResourceType.BOT_TOKEN, "T/*", PRINT));
        all.put("slack token - a", slack(ResourceType.BOT_TOKEN, "", PRINT));
        all.put("slack token T/U1 b", slack(ResourceType.BOT_TOKEN, "T/U1", OTHER_PRINT));
        all.put("slack token T1/U1 b", slack(ResourceType.BOT_TOKEN, "T1/U1", OTHER_PRINT));
        all.put("outline s1", outline("https://outline.example.test", "s1"));
        all.put("outline s2", outline("https://outline.example.test", "s2"));
        all.put("outline elsewhere s1", outline("https://other.example.test", "s1"));
        return all;
    }

    private static ProviderResource github(String origin, String parent, String id) {
        return new ProviderResource(IntegrationKind.GITHUB, origin, ResourceType.INSTALLATION, parent, id, null);
    }

    private static ProviderResource gitlab(String origin, ResourceType type, String parent, String id) {
        return new ProviderResource(IntegrationKind.GITLAB, origin, type, parent, id, null);
    }

    private static ProviderResource slack(ResourceType type, String parent, String id) {
        return new ProviderResource(IntegrationKind.SLACK, "https://slack.com", type, parent, id, null);
    }

    private static ProviderResource outline(String origin, String id) {
        return new ProviderResource(IntegrationKind.OUTLINE, origin, ResourceType.SUBSCRIPTION, "", id, null);
    }
}
