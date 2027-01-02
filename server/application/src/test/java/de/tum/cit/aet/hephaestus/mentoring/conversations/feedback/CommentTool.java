package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Note;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A tool that keeps its comments in memory, in place of the connected one. */
final class CommentTool implements Requests.Transport, ConnectionClients {
    private final Principal principal;
    private final NotebookProvider notebook;
    private final Map<String, Location> comments = new ConcurrentHashMap<>();

    /** For each write, whether a transaction was open when it reached the tool. */
    final List<Boolean> writes = new ArrayList<>();

    boolean losesAnswer;
    Runnable whenWritten = () -> {};

    CommentTool(Principal principal, long item) {
        this.principal = principal;
        String id = Long.toString(item);
        notebook =
                new NotebookProvider(Map.of(id, new Note(id, "book", "author", "words", Instant.EPOCH, "head", true)));
    }

    /** The notebook, under the name of the tool that the work comes from. */
    ActionDispatcher.Provider integration() {
        var notes = notebook.integration();
        var named = new Integration.Connect() {
            @Override
            public String provider() {
                return principal.integration();
            }

            @Override
            public Integration.Server inspect(ConnectionClient client) {
                return notebook.inspect(client);
            }

            @Override
            public Set<Requests.Read<?, ?>> reads() {
                return notebook.reads();
            }
        };
        return new Integration<>(named, notes.read(), notes.sync(), notes.access(), notes.listen(), notes.actions());
    }

    int comments() {
        return comments.size();
    }

    /** Somebody else deletes every comment, so nothing shows that Hephaestus wrote one. */
    void forget() {
        comments.clear();
    }

    @Override
    public Principal principal() {
        return principal;
    }

    @Override
    public ConnectionClient open(Receiver receiver) {
        return new ConnectionClient(receiver, this, notebook.reads());
    }

    @Override
    public ConnectionClient openForRemoval(Receiver receiver) {
        return open(receiver);
    }

    @Override
    public <T, P> SyncRun<T, P> sync(
            Receiver receiver,
            SyncRun.Pass pass,
            SyncExecutionHandle handle,
            Function<String, SyncRun.Coverage<T, P>> selections) {
        throw new UnsupportedOperationException("This tool has no sync");
    }

    @Override
    @SuppressWarnings("unchecked")
    public <Q, R> R read(Requests.Read<Q, R> operation, Q request) {
        if (operation != NotebookProvider.FIND) throw new AssertionError(operation.operation());
        return (R) Optional.ofNullable(comments.get(request));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <Q, R> R change(Requests.Change<Q, R> operation, Q request) {
        writes.add(TransactionSynchronizationManager.isActualTransactionActive());
        whenWritten.run();
        if (operation == NotebookProvider.REMOVE)
            return (R) Boolean.valueOf(comments.values().remove(request));
        var write = (NotebookProvider.Write) request;
        var location = new Location("comment-" + writes.size(), write.message().item());
        comments.put(write.key(), location);
        if (losesAnswer) throw new IllegalStateException("The answer was lost");
        return (R) location;
    }
}
