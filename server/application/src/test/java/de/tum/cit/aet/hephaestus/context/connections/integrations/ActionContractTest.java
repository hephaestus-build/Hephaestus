package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Absence;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Action;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Edit;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.EditTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Failure;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.FindResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.PerformResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.UndoResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction.Resolution;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Archive;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Notebook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Star;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

@Tag("unit")
class ActionContractTest {
    private static final Principal OWNER = new Principal(1, 1, 7, "NOTEBOOK", "team", "author");
    private static final Location LOCATION = new Location("note", "star");
    private static final UnconfirmedAction<Notebook.Address> STAR =
            new UnconfirmedAction<>(OWNER, "star", "key", "marker", new Notebook.Address("note", Optional.empty()));
    private final Map<String, ActionDispatcher.Recorded> recorded = new HashMap<>();
    private final ActionDispatcher dispatcher =
            new ActionDispatcher(Notebook.ACTIONS, key -> Optional.ofNullable(recorded.get(key)));
    private final Server server = new Server();

    private static final Change<Runnable, Boolean> SEND = new Change<>("notebook.send");

    private static final class Server implements Transport {
        private Principal principal = OWNER;
        private Optional<Location> remote = Optional.empty();
        private int changes;

        @Override
        public Principal principal() {
            return principal;
        }

        ConnectionClient reader() {
            return new ConnectionClient(new Requests.Receiver(1, 1), this, Set.of(Star.FIND, Archive.APPLIED));
        }

        private @Nullable Object lastChange;

        @Override
        @SuppressWarnings("unchecked")
        public <Q, R> R read(Read<Q, R> operation, Q request) {
            if (operation == Star.FIND) return (R) remote;
            if (operation == Archive.APPLIED) return (R) Boolean.FALSE;
            throw new AssertionError();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <Q, R> R change(Change<Q, R> operation, Q request) {
            if (operation == SEND) {
                ((Runnable) request).run();
                return (R) Boolean.TRUE;
            }
            ++changes;
            lastChange = request;
            if (operation == Archive.ARCHIVE) return (R) new Location(((Archive.Command) request).id(), "archive");
            if (operation == Star.PUT) remote = Optional.of(LOCATION);
            else if (operation == Star.DELETE && remote.orElseThrow().equals(request)) remote = Optional.empty();
            else throw new AssertionError();
            throw new IllegalStateException("Response lost");
        }
    }

    @Test
    void canReconcileTheSameAccountAfterDisconnectAndAnUncertainUndo() {
        assertThrows(IllegalStateException.class, () -> dispatcher.perform(STAR, server.reader(), operation -> {}));
        assertEquals(new Star.Key("note", "marker"), server.lastChange);
        server.principal = new Principal(1, 1, 7, "NOTEBOOK", "team", "other");
        assertEquals(Resolution.Unresolved.ADMINISTRATOR, dispatcher.find(STAR, server.reader()));
        server.principal = new Principal(1, 1, 9, "NOTEBOOK", "team", "author");
        assertEquals(Resolution.Unresolved.ADMINISTRATOR, dispatcher.find(STAR, server.reader()));
        server.principal = OWNER;
        var confirmed = assertInstanceOf(Resolution.Confirmed.class, dispatcher.find(STAR, server.reader()));
        assertEquals(1, server.changes);
        recorded.put(
                STAR.deliveryId(),
                new ActionDispatcher.Recorded(
                        OWNER, STAR.kind(), STAR.deliveryId(), "note", Optional.empty(), confirmed.result()));
        assertThrows(IllegalStateException.class, () -> dispatcher.undo(STAR, server.reader(), operation -> {}));
        assertEquals(UndoResult.UNDONE, dispatcher.undo(STAR, server.reader(), operation -> {}));
        assertEquals(2, server.changes);
        assertEquals(LOCATION, server.lastChange);
        assertEquals(Resolution.Absent.NO_COPY, dispatcher.find(STAR, server.reader()));
    }

    @Test
    void anAbsentStarCannotSettleAnArchive() {
        var archive = new UnconfirmedAction<>(
                OWNER, "archive", "key2", "marker", new Notebook.Address("note", Optional.empty()));
        assertEquals(Resolution.Unresolved.UNKNOWN, dispatcher.find(archive, server.reader()));
        assertEquals(Resolution.Absent.NO_COPY, dispatcher.find(STAR, server.reader()));
        assertEquals(0, server.changes);
    }

    record Correction(String originalKey, Location location) implements EditTarget {
        @Override
        public String item() {
            return "note";
        }

        @Override
        public Optional<String> thread() {
            return Optional.empty();
        }
    }

    @Test
    void undoMustNameTheSameItemAndThread() {
        recorded.put(
                "key",
                new ActionDispatcher.Recorded(
                        OWNER, "star", "key", "note", Optional.of("other"), new Performed(List.of(LOCATION))));
        assertThrows(SecurityException.class, () -> dispatcher.undo(STAR, server.reader(), operation -> {}));
    }

    @Test
    void anEditMustNameItsOriginalActionAndLocation() {
        var handler = new ActionHandler<Correction>() {
            @Override
            public PerformResult perform(Action<Correction, ActionClient> action) {
                return new Performed(List.of(action.target().location()));
            }

            @Override
            public FindResult find(Action<Correction, ConnectionClient> action) {
                return Failure.UNKNOWN;
            }
        };
        var edit = new Edit<>("correct", Correction.class, Absence.INCONCLUSIVE, handler, Set.of(Star.BINDING));
        var actions = new ActionDispatcher(
                List.of(
                        Notebook.ACTIONS.getFirst(),
                        new Integration.Act<>(
                                Integration.Operation.EDIT,
                                edit,
                                Set.of(Star.PUT),
                                Set.of(),
                                new Integration.Usage<>("Correct the note.", (input, seen) -> {
                                    if (input instanceof ActionInput.Edit e)
                                        return new Correction(e.originalKey(), e.message());
                                    throw new IllegalArgumentException();
                                }))),
                key -> Optional.ofNullable(recorded.get(key)));
        var original = new Performed(List.of(LOCATION));
        recorded.put("key", new ActionDispatcher.Recorded(OWNER, "star", "key", "note", Optional.empty(), original));
        var wrong = new UnconfirmedAction<>(
                OWNER, "correct", "edit", "marker", new Correction("key", new Location("different", "star")));
        assertThrows(SecurityException.class, () -> actions.perform(wrong, server.reader(), operation -> {}));
        var valid = new UnconfirmedAction<>(OWNER, "correct", "edit", "marker", new Correction("key", LOCATION));
        assertEquals(original, actions.perform(valid, server.reader(), operation -> {}));
        recorded.put("key", new ActionDispatcher.Recorded(OWNER, "star", "other", "note", Optional.empty(), original));
        assertThrows(SecurityException.class, () -> actions.perform(valid, server.reader(), operation -> {}));
    }

    @Test
    void archivesTheRequestedNoteWithItsOriginalKey() {
        var archive = new UnconfirmedAction<>(
                OWNER, "archive", "key2", "marker", new Notebook.Address("other-note", Optional.empty()));
        var result = dispatcher.perform(archive, server.reader(), operation -> {});
        assertEquals(new Archive.Command("other-note", "key2"), server.lastChange);
        assertEquals(new Performed(List.of(new Location("other-note", "archive"))), result);
    }

    @Test
    void theTransportCanCheckOnlyItsOwnChangeOnceDuringDispatch() {
        var checked = new ArrayList<String>();
        var transport = mock(Requests.RestWrite.class, call -> {
            call.getArgument(1, ProviderWriteGuard.class).requireAllowed(call.getArgument(2, String.class));
            return ResponseEntity.ok().build();
        });
        var held = new ArrayList<Runnable>();
        Requests.attempt(
                server.reader(),
                Set.of(SEND),
                checked::add,
                action -> action.sendAtTransport(SEND, permit -> {
                    Runnable send = () ->
                            permit.send(transport, Duration.ofSeconds(1), SEND, HttpMethod.POST, "", Void.class, "/");
                    held.add(send);
                    assertThrows(SecurityException.class, send::run);
                    return () -> {
                        assertThrows(
                                SecurityException.class,
                                () -> permit.send(
                                        transport,
                                        Duration.ofSeconds(1),
                                        new Change<>(SEND.operation()),
                                        HttpMethod.POST,
                                        "",
                                        Void.class,
                                        "/"));
                        send.run();
                        assertThrows(SecurityException.class, send::run);
                    };
                }));
        assertThrows(IllegalStateException.class, held.getFirst()::run);
        assertEquals(List.of(SEND.operation()), checked);
        assertThrows(
                IllegalStateException.class,
                () -> Requests.attempt(
                        server.reader(),
                        Set.of(SEND),
                        checked::add,
                        action -> action.sendAtTransport(SEND, permit -> () -> {})));
        assertEquals(List.of(SEND.operation()), checked);
    }

    @Test
    void theSdkMustCheckTheDeclaredChangeOnceAtTheTransport() {
        var checked = new ArrayList<String>();
        Requests.attempt(
                server.reader(),
                Set.of(SEND),
                checked::add,
                action -> action.sendAtTransport(SEND, permit -> {
                    assertThrows(SecurityException.class, () -> permit.admit(SEND));
                    return () -> {
                        assertThrows(SecurityException.class, () -> permit.admit(new Change<>(SEND.operation())));
                        permit.admit(SEND);
                        assertThrows(SecurityException.class, () -> permit.admit(SEND));
                    };
                }));
        assertEquals(List.of(SEND.operation()), checked);
    }

    @Test
    void anAttemptExpiresOnReturnAndOnFailure() {
        var held = new ArrayList<ActionClient>();
        var key = new Star.Key("note", "marker");
        Requests.attempt(server.reader(), Set.of(Star.PUT), operation -> {}, action -> {
            held.add(action);
            ReadClient reads = action;
            assertTrue(reads.send(Star.FIND, key).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> action.send(new Read<>(Star.FIND.operation()), key));
            assertThrows(IllegalArgumentException.class, () -> action.send(Star.DELETE, LOCATION));
            return Failure.REFUSED;
        });
        assertThrows(
                IllegalStateException.class,
                () -> Requests.attempt(server.reader(), Set.of(Star.PUT), operation -> {}, action -> {
                    held.add(action);
                    throw new IllegalStateException("Lost response");
                }));
        for (var writer : held) {
            assertThrows(IllegalStateException.class, () -> writer.send(Star.FIND, key));
            assertThrows(IllegalStateException.class, () -> writer.send(Star.PUT, key));
        }
        assertEquals(0, server.changes);
    }

    @Test
    void aReviewCanHaveSeveralLocationsButCannotHaveNone() {
        assertThrows(IllegalArgumentException.class, () -> new Performed(List.of()));
        var confirmed = new Performed(List.of(new Location("review", "summary"), new Location("reply", "line")));
        assertEquals(2, confirmed.locations().size());
    }
}
