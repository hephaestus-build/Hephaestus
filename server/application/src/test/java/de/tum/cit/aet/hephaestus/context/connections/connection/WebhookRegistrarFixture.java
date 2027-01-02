package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Waiting;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts.ProviderAccount;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLocks;
import de.tum.cit.aet.hephaestus.platform.web.errors.PublicAddressNotConfirmedException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

/**
 * One connection in memory, for the test of a provider's {@link WebhookSetup} with the {@link WebhookRegistrar}. Its
 * registrations keep the rules of the real {@link ProviderResourceRegistrations}: only a caller that read the present
 * webhooks changes them, and what a webhook replaces is released.
 */
public final class WebhookRegistrarFixture {
    private static final Set<ConnectionProblemType> DELIVERY_PROBLEMS =
            Set.of(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, ConnectionProblemType.WEBHOOK_HTTP_ERROR);

    /** The connection at one time. Any change of it supersedes an open registration. */
    private record State(ConnectionConfig config, long credentialsGeneration, WebhookSet held) {}

    /** The webhooks that the connection stores. */
    public WebhookSet held = WebhookSet.NONE;

    /** The webhooks whose removal was requested, in order. */
    public final List<ProviderResource> released = new ArrayList<>();

    public final Set<ConnectionProblemType> problems = EnumSet.noneOf(ConnectionProblemType.class);

    /** The projects that the unconfirmed webhooks among {@link #problems} name. */
    public Set<Long> withoutWebhook = Set.of();

    /** Whether the provider refused one of the unconfirmed webhooks, as the last report says. */
    public boolean refused;

    /** How often the connection announced that a webhook delivers again after a gap. */
    public int restored;

    public final Set<Long> monitored = new HashSet<>();

    /** The settings of the active connection, or {@code null} while none is active. */
    public @Nullable ConnectionConfig config;

    public boolean workspaceActive = true;
    public @Nullable String accountLogin = "my-org";
    public long credentialsGeneration = 7L;
    public @Nullable Instant rotationFailedAt;

    /** When to ask again, as the connection stores it. */
    private @Nullable Waiting wait;

    /** Each open registration, with the state that it started from. */
    private final Map<UUID, State> open = new HashMap<>();

    public final ProviderResourceRegistrations registrations = mock();
    public ClusterLock locks = ClusterLocks.free();

    private final WorkspaceConnectionRef ref;
    private final HeldResources resources;
    private final InstanceWebhooks providerChanges;
    private final ConnectionService connections = mock();
    private final ConnectionResources named = mock();
    private final WorkspaceProviderAccounts accounts = mock();
    private final Workspaces workspaces = mock();
    private final ConnectedRepositories repositories = mock();
    private final ConnectionWebhooks webhooks = mock();
    private final ConnectionProblemService recorder = mock();
    private final Clock clock = mock();
    private long version;
    private Instant time = Instant.parse("2026-01-01T00:00:00Z");
    private @Nullable WebhookRegistrar registrar;

    public WebhookRegistrarFixture(
            WorkspaceConnectionRef ref,
            ConnectionConfig config,
            HeldResources resources,
            InstanceWebhooks providerChanges) {
        this.ref = ref;
        this.config = config;
        this.resources = resources;
        this.providerChanges = providerChanges;
        connect();
        register();
        lenient()
                .when(accounts.providerAccount(ref.workspaceId(), ref.connectionId()))
                .thenAnswer(call -> Optional.ofNullable(accountLogin).map(ProviderAccount::new));
        lenient()
                .when(repositories.followedIds(ref.workspaceId(), ref.connectionId()))
                .thenAnswer(call -> Set.copyOf(monitored));
        lenient().when(clock.instant()).thenAnswer(call -> time);
        recordProblems();
        lenient().doAnswer(call -> wait = call.getArgument(1)).when(webhooks).storeWait(any(), any());
        lenient().doAnswer(call -> wait = null).when(webhooks).endWait(ref.workspaceId(), ref.connectionId());
    }

    public ConnectionFencingToken token() {
        return new ConnectionFencingToken(ref.connectionId(), ref.kind(), 3L, credentialsGeneration);
    }

    /** The check at the start of a connection and every 5 minutes. */
    public Outcome check(WebhookSetup setup) {
        return registrar().check(ref.workspaceId(), ref.connectionId(), setup, false, Duration.ZERO);
    }

    public Outcome checkAfterNewCredential(WebhookSetup setup) {
        return registrar()
                .checkAfterNewCredential(ref.workspaceId(), ref.connectionId(), setup, false, Duration.ZERO, false);
    }

    /** The check after a new credential, before the sync that this credential starts. */
    public Outcome checkBeforeASync(WebhookSetup setup) {
        return registrar()
                .checkAfterNewCredential(ref.workspaceId(), ref.connectionId(), setup, false, Duration.ZERO, true);
    }

    /** The check every 6 hours. */
    public Outcome readBack(WebhookSetup setup) {
        return registrar().check(ref.workspaceId(), ref.connectionId(), setup, true, Duration.ZERO);
    }

    public boolean isDue(WebhookSetup setup) {
        return registrar().isDue(ref.workspaceId(), ref.connectionId(), setup);
    }

    /** After a new credential. */
    public boolean isDueAgain(WebhookSetup setup) {
        return registrar().isDueAgain(ref.workspaceId(), ref.connectionId(), setup);
    }

    public void pass(Duration duration) {
        time = time.plus(duration);
    }

    /** Another server goes on with what the connection stores. */
    public void restart() {
        registrar = null;
    }

    public boolean hasOpenRegistration() {
        return !open.isEmpty();
    }

    public WebhookRegistrar registrar() {
        if (registrar == null) {
            registrar = new WebhookRegistrar(
                    connections,
                    named,
                    registrations,
                    webhooks,
                    accounts,
                    workspaces,
                    repositories,
                    recorder,
                    locks,
                    clock);
        }
        return registrar;
    }

    private void connect() {
        lenient()
                .when(workspaces.find(ref.workspaceId()))
                .thenAnswer(call -> Optional.of(new WorkspaceFacts(
                        ref.workspaceId(),
                        "team",
                        "Team",
                        false,
                        workspaceActive ? WorkspaceFacts.State.ACTIVE : WorkspaceFacts.State.SUSPENDED)));
        lenient()
                .when(connections.findInWorkspace(ref.workspaceId(), ref.connectionId()))
                .thenAnswer(call -> Optional.ofNullable(config).map(this::connection));
        lenient()
                .when(named.hookResource(eq(ref.kind()), any(), any(), any()))
                .thenAnswer(call -> resources.hook(call.getArgument(1), call.getArgument(2), call.getArgument(3)));
    }

    /** The row as it is now. A later change does not reach it, as with a read outside a transaction. */
    private Connection connection(ConnectionConfig now) {
        Connection row = mock();
        Set<ConnectionProblemType> reported = Set.copyOf(problems);
        Set<Long> projects = reported.contains(ConnectionProblemType.WEBHOOK_UNAVAILABLE) ? withoutWebhook : Set.of();
        ConnectionFencingToken token = token();
        lenient().when(row.getKind()).thenReturn(ref.kind());
        lenient().when(row.getState()).thenReturn(ConnectionState.ACTIVE);
        lenient().when(row.getId()).thenReturn(ref.connectionId());
        lenient().when(row.toRef()).thenReturn(ref);
        lenient().when(row.fencingToken()).thenReturn(token);
        lenient().when(row.getVersion()).thenReturn(version);
        lenient().when(row.getLifecycleGeneration()).thenReturn(token.lifecycleGeneration());
        lenient().when(row.getCredentialsGeneration()).thenReturn(token.credentialGeneration());
        lenient().when(row.getCredentialsReencryptionFailedAt()).thenReturn(rotationFailedAt);
        lenient().when(row.getConfig()).thenReturn(now);
        lenient()
                .when(row.hasReported(any()))
                .thenAnswer(call -> reported.contains(call.<ConnectionProblemType>getArgument(0)));
        lenient().when(row.projectsWithoutWebhook()).thenReturn(projects);
        lenient().when(row.webhookWait()).thenReturn(wait);
        return row;
    }

    private void register() {
        lenient()
                .when(registrations.hooks(ref.workspaceId(), ref.connectionId()))
                .thenAnswer(call -> held);
        lenient()
                .when(registrations.beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenAnswer(call -> {
                    requireRead(call.getArgument(3), call.getArgument(4));
                    UUID id = UUID.randomUUID();
                    open.put(id, now());
                    return id;
                });
        lenient()
                .when(registrations.completeRegistration(anyLong(), anyLong(), any(), any(), any()))
                .thenAnswer(call -> settle(Map.of(call.getArgument(2), call.getArgument(3)), call.getArgument(4)));
        lenient()
                .when(registrations.completeRegistrations(anyLong(), anyLong(), any(), any()))
                .thenAnswer(call -> settle(call.getArgument(2), call.getArgument(3)));
        lenient()
                .doAnswer(call -> open.remove(call.<UUID>getArgument(2)))
                .when(registrations)
                .cancelRegistration(anyLong(), anyLong(), any());
        lenient()
                .doAnswer(call -> {
                    open.remove(call.<UUID>getArgument(2));
                    return released.add(call.getArgument(3));
                })
                .when(registrations)
                .discardRegistration(anyLong(), anyLong(), any(), any());
        lenient()
                .when(registrations.recordOwnership(anyLong(), anyLong(), any(), any(), any()))
                .thenAnswer(call -> {
                    if (!Objects.equals(call.getArgument(2), version)) return false;
                    version++;
                    held = held.withOwnership(call.getArgument(3), call.getArgument(4));
                    return true;
                });
        lenient()
                .doAnswer(call -> {
                    requireRead(call.getArgument(3), call.getArgument(4));
                    WebhookSet kept = held.without(call.<Predicate<Hook>>getArgument(5));
                    released.addAll(without(held, kept));
                    held = kept;
                    return null;
                })
                .when(registrations)
                .releaseHooks(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
    }

    private State now() {
        return new State(Objects.requireNonNull(config), credentialsGeneration, held);
    }

    private void requireRead(long generation, WebhookSet read) {
        if (config == null || generation != credentialsGeneration || !read.equals(held)) {
            throw new ObjectOptimisticLockingFailureException(Connection.class, ref.connectionId());
        }
        if (!providerChanges.providerChangesAllowed()) throw new PublicAddressNotConfirmedException();
    }

    /** Every webhook or none, and the ones that they displace. */
    private boolean settle(Map<UUID, ProviderResource> created, UnaryOperator<WebhookSet> update) {
        boolean current = config != null && created.keySet().stream().allMatch(id -> now().equals(open.get(id)));
        if (current) {
            WebhookSet after = update.apply(held);
            assertThat(resources(after)).containsAll(created.values());
            released.addAll(without(held, after));
            if (!Objects.equals(held.registration(), after.registration())) problems.removeAll(DELIVERY_PROBLEMS);
            held = after;
        } else {
            released.addAll(created.values());
        }
        created.keySet().forEach(open::remove);
        return current;
    }

    private List<ProviderResource> resources(WebhookSet set) {
        return set.hooks().stream()
                .map(webhook -> resources.hook(Objects.requireNonNull(config), set, webhook))
                .toList();
    }

    private List<ProviderResource> without(WebhookSet set, WebhookSet excluded) {
        var identities =
                resources(excluded).stream().map(ProviderResource::identity).collect(Collectors.toSet());
        return resources(set).stream()
                .filter(resource -> !identities.contains(resource.identity()))
                .toList();
    }

    private void recordProblems() {
        lenient()
                .doAnswer(call -> {
                    if (!token().equals(call.getArgument(0))) return null;
                    version++;
                    return call.<Boolean>getArgument(3)
                            ? problems.remove(call.<ConnectionProblemType>getArgument(2))
                            : problems.add(call.getArgument(2));
                })
                .when(recorder)
                .observeWebhooks(any(), eq(ref.workspaceId()), any(), anyBoolean());
        lenient()
                .doAnswer(call -> {
                    if (!token().equals(call.getArgument(0))) return null;
                    withoutWebhook = call.getArgument(2);
                    refused = call.getArgument(3);
                    return problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
                })
                .when(recorder)
                .reportUnconfirmedWebhooks(any(), eq(ref.workspaceId()), any(), anyBoolean());
        lenient().doAnswer(call -> restored++).when(recorder).reportRestoredAccess(any(), eq(ref.workspaceId()));
        lenient()
                .doAnswer(call -> {
                    if (!held.equals(call.getArgument(2))) return null;
                    if (call.<Boolean>getArgument(4)) problems.removeAll(DELIVERY_PROBLEMS);
                    problems.addAll(call.<Set<ConnectionProblemType>>getArgument(3));
                    return null;
                })
                .when(recorder)
                .observeDeliveries(eq(ref.connectionId()), eq(ref.workspaceId()), any(), any(), anyBoolean());
    }
}
