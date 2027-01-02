package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

/**
 * The account type recorded for GitLab users, on the rows the user writes leave: GitLab's own {@code bot} flag decides
 * it whatever the login, and a write that does not carry the flag keeps the type already stored.
 */
class GitLabUserTypeIntegrationTest extends BaseIntegrationTest {

    private static final String SERVER_URL = "https://gitlab.fixture.invalid";
    private static final long SERVICE_ACCOUNT = 90_393L;
    private static final long STUDENT = 18_024L;
    private static final long TOKEN_BOT = 88_212L;

    @Autowired
    private ProviderUserRepository userRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private GitLabUserService gitLabUserService;

    @Autowired
    private ErasedScmPeople erased;

    @Autowired
    private GitLabGraphQlResponseHandler responseHandler;

    @Autowired
    private IdentityProviderLookup identityProviders;

    @Autowired
    private GitLabSyncProperties gitLabProperties;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private long serverId;

    @BeforeEach
    void provider() {
        databaseTestUtils.cleanDatabase();
        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER_URL)
                .orElseGet(() ->
                        identityProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, SERVER_URL)));
        serverId = Objects.requireNonNull(provider.getId());
    }

    @Test
    void shouldRecordTheTypeGitLabReportsWhateverTheLogin() {
        // An access-token bot recorded from its login alone, before GitLab said otherwise.
        store(new GitLabUserLookup(gid(TOKEN_BOT), "group_319719_bot_8abdb42c", "Token", null, null, null, null));
        assertThat(type(TOKEN_BOT)).isEqualTo(ProviderUser.Type.BOT);

        Map<Long, GitLabUserLookup> reported = canonicalUsers(List.of(
                node(SERVICE_ACCOUNT, "heph_course_fixture_tutor_e2e", true),
                node(STUDENT, "ab12cde", false),
                node(TOKEN_BOT, "group_319719_bot_8abdb42c", false)));
        reported.values().forEach(this::store);

        assertThat(type(SERVICE_ACCOUNT)).isEqualTo(ProviderUser.Type.BOT);
        assertThat(type(STUDENT)).isEqualTo(ProviderUser.Type.USER);
        assertThat(type(TOKEN_BOT)).isEqualTo(ProviderUser.Type.USER);
    }

    @ParameterizedTest
    @CsvSource({
        "group_319719_bot_8abdb42c, false",
        "group_319719_bot_8abdb42c, true",
        "heph_course_fixture_tutor_e2e, false",
        "heph_course_fixture_tutor_e2e, true"
    })
    void shouldKeepTheTypeGitLabStatedThroughWritesThatDoNotSayItUntilGitLabStatesAnother(String login, boolean bot) {
        ProviderUser.Type stated = bot ? ProviderUser.Type.BOT : ProviderUser.Type.USER;
        store(canonicalUsers(List.of(node(SERVICE_ACCOUNT, login, bot))).get(SERVICE_ACCOUNT));
        assertThat(type(SERVICE_ACCOUNT)).isEqualTo(stated);

        // A webhook's user, and a read that did not carry the flag.
        storeHookUser(new GitLabWebhookUser(SERVICE_ACCOUNT, login, "Account", null, null));
        store(canonicalUsers(List.of(node(SERVICE_ACCOUNT, login, null))).get(SERVICE_ACCOUNT));
        // A member webhook or listing without the flag, whose login-based guess applies only to a new user.
        transactionTemplate.executeWithoutResult(status -> userRepository.upsertUser(
                SERVICE_ACCOUNT,
                serverId,
                login,
                "Account",
                "",
                "",
                GitLabUserClassifier.nativeType(null),
                GitLabUserClassifier.insertionType(login, null),
                null,
                null,
                null));
        // A saved sign-in profile, which states no type.
        transactionTemplate.executeWithoutResult(status ->
                userRepository.upsertUser(SERVICE_ACCOUNT, serverId, login, "Account", "", "", null, null, null, null));
        assertThat(type(SERVICE_ACCOUNT)).isEqualTo(stated);

        store(canonicalUsers(List.of(node(SERVICE_ACCOUNT, login, !bot))).get(SERVICE_ACCOUNT));
        assertThat(type(SERVICE_ACCOUNT)).isEqualTo(bot ? ProviderUser.Type.USER : ProviderUser.Type.BOT);
    }

    @Test
    void shouldRefuseASecondWriterUntilTheFirstReleasesTheLogin() {
        var first = new GitLabUserLookup(gid(STUDENT), "shared", "First", null, null, null, false);
        var second = new GitLabUserLookup(gid(SERVICE_ACCOUNT), "SHARED", "Second", null, null, null, false);
        var other = new TransactionTemplate(Objects.requireNonNull(transactionTemplate.getTransactionManager()));
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        transactionTemplate.executeWithoutResult(status -> {
            assertThat(userRepository.tryAcquireLoginLock("shared", serverId)).isTrue();
            assertThatThrownBy(() -> other.executeWithoutResult(attempt -> store(second)))
                    .isInstanceOf(CannotAcquireLockException.class);
            store(first);
        });

        assertThat(userRepository.findByNativeIdAndServerId(SERVICE_ACCOUNT, serverId))
                .isEmpty();
        store(second);
        assertThat(userRepository
                        .findByNativeIdAndServerId(SERVICE_ACCOUNT, serverId)
                        .orElseThrow()
                        .getLogin())
                .isEqualTo("SHARED");
        assertThat(userRepository
                        .findByNativeIdAndServerId(STUDENT, serverId)
                        .orElseThrow()
                        .getLogin())
                .isNotEqualToIgnoringCase("shared");
    }

    @Test
    void shouldResolveAReusedLoginFromProviderEvidenceWithoutChangingEitherNativeIdentity() {
        store(new GitLabUserLookup(gid(STUDENT), "original", "First", null, null, null, false));
        long first = userRepository
                .findByNativeIdAndServerId(STUDENT, serverId)
                .orElseThrow()
                .getId();
        store(new GitLabUserLookup(gid(SERVICE_ACCOUNT), "other", "Second", null, null, null, false));
        long second = userRepository
                .findByNativeIdAndServerId(SERVICE_ACCOUNT, serverId)
                .orElseThrow()
                .getId();

        // The provider has reassigned the login before the old account's rename reaches this mirror.
        store(new GitLabUserLookup(gid(SERVICE_ACCOUNT), "original", "Second", null, null, null, false));
        store(new GitLabUserLookup(gid(STUDENT), "renamed", "First", null, null, null, false));

        var original =
                userRepository.findByNativeIdAndServerId(STUDENT, serverId).orElseThrow();
        var replacement = userRepository
                .findByNativeIdAndServerId(SERVICE_ACCOUNT, serverId)
                .orElseThrow();
        assertThat(original.getId()).isEqualTo(first);
        assertThat(original.getLogin()).isEqualTo("renamed");
        assertThat(replacement.getId()).isEqualTo(second);
        assertThat(replacement.getLogin()).isEqualTo("original");
    }

    @Test
    void shouldRecordAFirstSeenAccountWhoseTypeIsUnknownAsAUser() {
        storeHookUser(new GitLabWebhookUser(STUDENT, "ab12cde", "Muster, Max (Erika)", null, null));

        assertThat(type(STUDENT)).isEqualTo(ProviderUser.Type.USER);
    }

    /** What GitLab reports for {@code nodes} through the canonical user read, decoded as in production. */
    private Map<Long, GitLabUserLookup> canonicalUsers(List<Map<String, @Nullable Object>> nodes) {
        ClientGraphQlResponse response = GraphQlResponses.of(Map.of("users", Map.of("nodes", nodes)), List.of());
        GitLabGraphQlClientProvider clients = mock(GitLabGraphQlClientProvider.class);
        when(clients.forScope(any(), any())).thenReturn(ScriptedGraphQlClient.of(request -> Mono.just(response)));
        GitLabUserService service = new GitLabUserService(
                userRepository,
                erased,
                identityProviders,
                gitLabProperties,
                provided(clients),
                provided(responseHandler));
        return service.fetchCanonicalUsers(
                1L,
                nodes.stream()
                        .map(node ->
                                GitLabSyncConstants.extractNumericId((String) Objects.requireNonNull(node.get("id"))))
                        .toList());
    }

    /** A webhook's user on an admitted route, which GitLab reports with the webhook's profile and no bot flag. */
    private void storeHookUser(GitLabWebhookUser user) {
        long id = Objects.requireNonNull(user.id());
        var route = new GitLabEventPreparation.AdmittedRoute(1L, 1L, serverId, 1L, "group", new Event.Connection() {});
        var reported = new GitLabUserLookup(gid(id), user.username(), user.name(), null, null, null, null);
        transactionTemplate.executeWithoutResult(status -> GitLabRouteTestFixtures.handle(
                route, Map.of(id, reported), null, () -> gitLabUserService.findOrCreateUser(user, serverId)));
    }

    private void store(@Nullable GitLabUserLookup lookup) {
        transactionTemplate.executeWithoutResult(
                status -> gitLabUserService.findOrCreateUser(Objects.requireNonNull(lookup), serverId));
    }

    private ProviderUser.Type type(long nativeId) {
        return userRepository
                .findByNativeIdAndServerId(nativeId, serverId)
                .orElseThrow()
                .getType();
    }

    /** A {@code GitLabUserFields} node; {@code bot} is left out when {@code null}, as a response that lacks it. */
    private static Map<String, @Nullable Object> node(long nativeId, String username, @Nullable Boolean bot) {
        Map<String, @Nullable Object> node = new HashMap<>();
        node.put("id", gid(nativeId));
        node.put("username", username);
        node.put("name", username);
        node.put("avatarUrl", null);
        node.put("webUrl", SERVER_URL + "/" + username);
        node.put("publicEmail", null);
        if (bot != null) {
            node.put("bot", bot);
        }
        return node;
    }

    private static String gid(long nativeId) {
        return "gid://gitlab/User/" + nativeId;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provided(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(bean);
        return provider;
    }
}
