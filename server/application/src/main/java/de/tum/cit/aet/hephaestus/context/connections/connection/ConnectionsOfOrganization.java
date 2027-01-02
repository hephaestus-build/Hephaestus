package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Questions that the connections of several workspaces answer together, such as whether another one holds the same token.
 * Each visit binds one workspace of the organization, and the binding of the caller returns after the last. A visit
 * compares what it reads and returns the answer: no token of another workspace leaves it.
 */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class ConnectionsOfOrganization {
    private final ConnectionRepository connections;
    private final ActorPlaces places;
    private final EntityManager entities;

    /** Whether the answer is yes for a workspace that has, or had, a connection of this kind. */
    @Transactional(readOnly = true)
    public boolean any(IntegrationKind kind, LongPredicate question) {
        var found = new AtomicBoolean();
        visit(workspacesWith(kind), workspace -> {
            if (!found.get()) found.set(question.test(workspace));
        });
        return found.get();
    }

    /** What the workspaces with a connection of this kind answer, in the order of their IDs. */
    @Transactional(readOnly = true)
    public <T> List<T> collect(IntegrationKind kind, LongFunction<List<T>> read) {
        return collected(workspacesWith(kind), read);
    }

    @Transactional(readOnly = true)
    public <T> List<T> collect(Collection<Long> workspaces, LongFunction<List<T>> read) {
        return collected(workspaces, read);
    }

    private <T> List<T> collected(Collection<Long> workspaces, LongFunction<List<T>> read) {
        var found = new ArrayList<T>();
        visit(workspaces, workspace -> found.addAll(read.apply(workspace)));
        return List.copyOf(found);
    }

    /** What all workspaces of the organization answer. */
    @Transactional(readOnly = true)
    public <T> List<T> collect(LongFunction<List<T>> read) {
        var found = new ArrayList<T>();
        entities.flush();
        places.inOwnWorkspaces(workspace -> {
            found.addAll(read.apply(workspace));
            entities.flush();
        });
        return List.copyOf(found);
    }

    /** One step for a workspace that the caller took from a stored row. */
    @Transactional
    public <T> T in(long workspace, Supplier<T> step) {
        return visited(workspace, step);
    }

    private <T> T visited(long workspace, Supplier<T> step) {
        var result = new AtomicReference<T>();
        visit(List.of(workspace), _ -> result.set(step.get()));
        return Objects.requireNonNull(result.get());
    }

    /** Reads one connection and forgets it, so that the caller never writes it under its own workspace. */
    @Transactional(readOnly = true)
    public <T> Optional<T> read(WorkspaceConnectionRef ref, Function<Connection, Optional<T>> read) {
        return visited(
                ref.workspaceId(),
                () -> connections
                        .findByIdAndWorkspaceId(ref.connectionId(), ref.workspaceId())
                        .flatMap(connection -> {
                            var answer = read.apply(connection);
                            entities.detach(connection);
                            return answer;
                        }));
    }

    /** Each write needs the workspace of its own row, so the changes of the caller and of a visit never mix. */
    private void visit(Collection<Long> workspaces, LongConsumer visit) {
        entities.flush();
        places.inOwnWorkspaces(workspaces, workspace -> {
            visit.accept(workspace);
            entities.flush();
        });
    }

    private List<Long> workspacesWith(IntegrationKind kind) {
        entities.flush();
        return connections.findWorkspaceIds(kind.name());
    }
}
