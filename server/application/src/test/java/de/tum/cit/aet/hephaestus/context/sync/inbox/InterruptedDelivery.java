package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import java.util.Objects;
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
        this.jdbc = context.getBean("fixtureJdbc", JdbcTemplate.class);
        this.workspaceId = workspaceId;
    }

    /** Suspends the workspace after dispatch but before the handler asks for its grant. */
    public SourceWrites suspendingBeforeTheRead() {
        var writes = context.getBean(SourceWrites.class);
        var interrupted = mock(SourceWrites.class, delegatesTo(writes));
        doAnswer(read -> {
                    suspend();
                    return writes.find(workspaceId, IntegrationKind.GITHUB);
                })
                .when(interrupted)
                .find(workspaceId, IntegrationKind.GITHUB);
        return interrupted;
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
    public String handle(EventHandler handler, String subject, byte[] payload) {
        return onServer(
                handler,
                server ->
                        StoredEventHandling.handle(server.store, server.consumer, jdbc, workspaceId, subject, payload));
    }

    /** Resumes the workspace and handles the event again. Returns its state. */
    public String handleAfterTheResume(EventHandler handler) {
        change(Workspace::resume);
        return handleAgain(handler);
    }

    /** Handles the waiting event again. Returns its state. */
    public String handleAgain(EventHandler handler) {
        return onServer(handler, server -> {
            // A refused write waits for its next attempt.
            jdbc.update("UPDATE provider_event SET available_at = now() WHERE workspace_id = ?", workspaceId);
            server.runOnce();
            return Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT state FROM provider_event WHERE workspace_id = ?", String.class, workspaceId));
        });
    }

    private String onServer(EventHandler handler, Function<InboxServer, String> work) {
        try (var server =
                new InboxServer(context, context.getBean(ProviderEventConsumerProperties.class), List.of(), handler)) {
            return work.apply(server);
        }
    }

    public void suspend() {
        commit(() -> change(Workspace::suspend));
    }

    /** Commits on another connection, as the request of an admin does. */
    private static void commit(Runnable change) {
        try {
            CompletableFuture.runAsync(OrganizationJobs.capture(change)).get(20, TimeUnit.SECONDS);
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
