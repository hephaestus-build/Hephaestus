package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/** One GitHub event that the inbox delivers to a handler while an admin suspends its workspace or replaces its token. */
public final class InterruptedDelivery {
    private final ApplicationContext context;
    private final JdbcTemplate jdbc;
    private final long workspaceId;

    public InterruptedDelivery(ApplicationContext context, long workspaceId) {
        this.context = context;
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.workspaceId = workspaceId;
    }

    /** The scopes of the server, but the workspace is suspended just before the handler gets its answer. */
    public ScopeIdResolver suspendingBeforeTheRead() {
        var scopes = context.getBean(ScopeIdResolver.class);
        return new ScopeIdResolver() {
            @Override
            public Optional<Long> findScopeIdByOrgLogin(String organizationLogin) {
                suspend();
                return scopes.findScopeIdByOrgLogin(organizationLogin);
            }

            @Override
            public Optional<Long> findScopeIdByRepositoryName(String repositoryNameWithOwner) {
                suspend();
                return scopes.findScopeIdByRepositoryName(repositoryNameWithOwner);
            }
        };
    }

    /** The source writes of the server, but the workspace is suspended after the step began and before its write. */
    public SourceWrites suspendingInTheStep() {
        return interruptedBeforeTheWrite(this::suspend);
    }

    /** The source writes of the server, but the connection gets a new token after the read and before its write. */
    public SourceWrites replacingTheTokenAfterTheRead() {
        return interruptedBeforeTheWrite(() -> commit(() -> {
            var connections = context.getBean(ConnectionRepository.class);
            var connection = connections.findByWorkspaceId(workspaceId).getFirst();
            connection.setCredentials(
                    new BearerToken("replaced", null), context.getBean(CredentialBundleConverter.class));
            connections.saveAndFlush(connection);
        }));
    }

    private SourceWrites interruptedBeforeTheWrite(Runnable interruption) {
        var writes = context.getBean(SourceWrites.class);
        var interrupted = mock(SourceWrites.class, delegatesTo(writes));
        doAnswer(write -> {
                    interruption.run();
                    return writes.write(
                            write.<SourceGrant>getArgument(0),
                            Objects.requireNonNull(write.<Supplier<?>>getArgument(1)));
                })
                .when(interrupted)
                .write(any(), any());
        return interrupted;
    }

    /** Stores the event and handles it until it ends or waits. Returns its state. */
    public String handle(ProviderEventHandler<?> handler, String subject, byte[] payload) {
        return onServer(
                handler,
                server ->
                        StoredEventHandling.handle(server.store, server.consumer, jdbc, workspaceId, subject, payload));
    }

    /** Resumes the workspace and handles the event again. Returns its state. */
    public String handleAfterTheResume(ProviderEventHandler<?> handler) {
        change(Workspace::resume);
        return handleAgain(handler);
    }

    /** Handles the waiting event again. Returns its state. */
    public String handleAgain(ProviderEventHandler<?> handler) {
        return onServer(handler, server -> {
            // A refused write waits for its next attempt.
            jdbc.update("UPDATE provider_event SET available_at = to_timestamp(0) WHERE workspace_id = ?", workspaceId);
            server.runOnce();
            return Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT state FROM provider_event WHERE workspace_id = ?", String.class, workspaceId));
        });
    }

    private String onServer(ProviderEventHandler<?> handler, Function<InboxServer, String> work) {
        try (var own = new OwnInbox(context);
                var server = new InboxServer(
                        context, own, context.getBean(ProviderEventConsumerProperties.class), List.of(), handler)) {
            own.ownWorkspace(workspaceId);
            return work.apply(server);
        }
    }

    public void suspend() {
        commit(() -> change(Workspace::suspend));
    }

    /** Commits on another connection, as the request of an admin does. */
    private static void commit(Runnable change) {
        try {
            CompletableFuture.runAsync(change, Thread::startVirtualThread).get(20, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new IllegalStateException("The change of the admin was not committed", failure);
        }
    }

    private void change(Consumer<Workspace> change) {
        var workspaces = context.getBean(WorkspaceRepository.class);
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        change.accept(workspace);
        workspaces.saveAndFlush(workspace);
    }
}
