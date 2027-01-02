package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Admission;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Delivery;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.EventAdmission;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Inbox;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Receipt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Step;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Transaction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Coverage;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Found;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.FullPageRequest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Gone;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.ListKey;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Removal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Stored;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Transactions;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Unavailable;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.ExampleNotes;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Note;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Notebook;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class NotebookContractTest {
    private static final ListKey FIRST = new ListKey("first", "notes");
    private static final ListKey SECOND = new ListKey("second", "notes");
    private static final ListKey TREE = new ListKey("first", "tree");
    private static final ConnectionVersion VERSION = new ConnectionVersion(1, 1);
    private final Map<String, Answer<Note>> answers = new HashMap<>();
    private final Map<ListKey, Queue<Page<List<Note>>>> pages = new HashMap<>();
    private final Map<String, Note> stored = new HashMap<>();
    private static final Receiver RECEIVER = new Receiver(1, 1);
    private final Set<Receipt> receipts = new HashSet<>();
    private boolean stopBeforeCommit;
    private boolean inTransaction;
    private int changes;
    private Runnable duringLookup = () -> {};
    private Notebook.ServerInfo server = new Notebook.ServerInfo("1", true);
    private static final Read<Instant, List<Note>> WINDOW = new Read<>("changedSince");
    private final ConnectionClient client = new ConnectionClient(
            RECEIVER,
            new Transport() {
                @Override
                public Principal principal() {
                    return new Principal(1, 1, 7, "NOTEBOOK", "team", "mine");
                }

                @Override
                @SuppressWarnings("unchecked")
                public <Q, R> R read(Read<Q, R> operation, Q request) {
                    if (operation == WINDOW) return (R) List.of();
                    if (operation == Notebook.SERVER) return (R) server;
                    if (operation == Notebook.LIST)
                        return (R) Objects.requireNonNull(pages.get(((FullPageRequest) request).key()))
                                .remove();
                    if (operation == Notebook.GET) {
                        duringLookup.run();
                        return (R) Objects.requireNonNull(answers.get(request));
                    }
                    throw new AssertionError("Unexpected read");
                }

                @Override
                public <Q, R> R change(Change<Q, R> operation, Q request) {
                    throw new AssertionError("Unexpected action");
                }
            },
            Set.of(WINDOW, Notebook.SERVER, Notebook.GET, Notebook.LIST));
    private final ExampleNotes examples = new ExampleNotes(stored, 7);
    private final Transactions transactions = new Transactions() {
        @Override
        public <R> R commit(ConnectionVersion version, Supplier<R> change) {
            assertEquals(VERSION, version);
            var before = Map.copyOf(stored);
            try {
                return change.get();
            } catch (RuntimeException failure) {
                stored.clear();
                stored.putAll(before);
                throw failure;
            }
        }
    };

    private static Note note(String id, String book, String revision) {
        return new Note(id, book, "mine", "words", Instant.EPOCH, revision, true);
    }

    private void seed(String id, String book) {
        stored.put(id, note(id, book, "old"));
    }

    private final SyncExecutionHandle handle = mock();

    private SyncRun<Note, List<Note>> run(ListKey... keys) {
        return run(SyncRun.Pass.FULL, keys);
    }

    private SyncRun<Note, List<Note>> run(SyncRun.Pass pass, ListKey... keys) {
        var before = new HashMap<String, Stored>();
        stored.forEach((id, row) -> before.put(id, new Stored(row.book(), 7)));
        var required = new HashMap<ListKey, Read<FullPageRequest, Page<List<Note>>>>();
        for (var key : keys) required.put(key, Notebook.LIST);
        return new SyncRun<>(
                client, VERSION, transactions, pass, handle, name -> new Coverage<>(before, required, Notebook.NOTES));
    }

    private void page(ListKey key, Optional<String> cursor, String... ids) {
        var notes = Arrays.stream(ids)
                .map(id -> note(id, key.container(), "opaque"))
                .toList();
        pages.computeIfAbsent(key, ignored -> new ArrayDeque<>()).add(new Page<>(List.of(ids), cursor, notes));
    }

    @Test
    void incompletePassesCannotProveAnItemDisappeared() {
        seed("a", "first");
        for (var pass : SyncRun.Pass.values()) {
            var run = run(pass, FIRST);
            assertSame(handle, run.handle());
            assertSame(pass, run.pass());
            page(FIRST, Optional.empty());
            var type = run.itemType("notes");
            type.listing("first", "notes").fetchNextPage();
            assertEquals(
                    pass == SyncRun.Pass.FULL ? 1 : 0, type.missing("first").size());
            when(handle.firstRead()).thenReturn(true);
            assertTrue(type.missing("first").isEmpty());
            when(handle.firstRead()).thenReturn(false);
            when(handle.stopsHere()).thenReturn(true);
            assertTrue(type.missing("first").isEmpty());
            when(handle.stopsHere()).thenReturn(false);
        }
    }

    @Test
    void refusesAnUndeclaredOperationEvenWithTheSameName() {
        var forged = new Read<String, String>(Notebook.GET.operation());
        assertThrows(IllegalArgumentException.class, () -> client.send(forged, "a"));
    }

    @Test
    void requiresEveryListOfTheSameBookAndExcludesMoves() {
        seed("a", "first");
        seed("b", "first");
        seed("c", "second");
        var run = run(FIRST, TREE, SECOND).itemType("notes");
        page(FIRST, Optional.empty());
        page(TREE, Optional.of("more"));
        page(TREE, Optional.empty());
        page(SECOND, Optional.of("more"), "b");
        run.listing("first", "notes").fetchNextPage();
        assertTrue(run.missing("first").isEmpty());
        run.listing("first", "tree").fetchNextPage();
        assertTrue(run.missing("first").isEmpty());
        run.listing("first", "tree").fetchNextPage();
        assertEquals(2, run.missing("first").size());
        run.listing("second", "notes").fetchNextPage();
        assertTrue(run.missing("second").isEmpty());
        var missing = run.missing("first").getFirst();
        answers.put("a", new Gone<>("b"));
        assertThrows(IllegalStateException.class, () -> missing.lookup());
        answers.put("a", new Unavailable<>());
        assertThrows(IllegalStateException.class, () -> missing.lookup().remove(item -> stored.remove(item.id())));
        answers.put("a", new Gone<>("a"));
        missing.lookup().remove(item -> stored.remove(item.id()));
        assertEquals(Set.of("b", "c"), stored.keySet());
    }

    @Test
    void keepsASelectedObjectAndRejectsAMismatchedPayload() {
        seed("a", "first");
        var notes = run(FIRST).itemType("notes");
        page(FIRST, Optional.empty());
        notes.listing("first", "notes").fetchNextPage();
        var missing = notes.missing("first").getFirst();
        answers.put("a", new Found<>("a", note("b", "first", "x")));
        assertThrows(IllegalStateException.class, missing::lookup);
        answers.put("a", new Found<>("a", note("a", "first", "v2")));
        var current = missing.lookup();
        assertTrue(current.reason().isEmpty());
        assertThrows(IllegalStateException.class, () -> current.remove(item -> stored.remove(item.id())));
        assertTrue(stored.containsKey("a"));
        answers.put("a", new Found<>("a", note("a", "third", "v2")));
        assertEquals(Optional.of(Removal.OUT_OF_SELECTION), missing.lookup().reason());
    }

    @Test
    void separatesItemTypesAndNeverInfersAbsenceFromAWindow() {
        seed("a:1/2", "first");
        var run = run(FIRST);
        var notes = run.itemType("notes");
        var other = run.itemType("other");
        page(FIRST, Optional.empty(), "a:1/2");
        page(FIRST, Optional.empty());
        other.listing("first", "notes").fetchNextPage();
        assertTrue(notes.missing("first").isEmpty());
        notes.listing("first", "notes").fetchNextPage();
        assertEquals(1, notes.missing("first").size());
        assertTrue(other.missing("first").isEmpty());
        assertSame(notes, run.itemType("notes"));

        var window = run();
        window.client().send(WINDOW, Instant.EPOCH);
        assertTrue(window.itemType("notes").missing("first").isEmpty());
        assertThrows(
                IllegalArgumentException.class, () -> window.itemType("notes").listing("first", "notes"));
    }

    @Test
    void nextSyncRepairsAMissedEventAndADeletedNote() {
        seed("changed", "first");
        seed("deleted", "second");
        page(FIRST, Optional.empty(), "changed");
        page(SECOND, Optional.empty());
        // The list returned the full note. A second request for it would fail.
        answers.put("deleted", new Gone<>("deleted"));
        examples.sync().sync(run(FIRST, SECOND));
        assertEquals(Set.of("changed"), stored.keySet());
        assertEquals("opaque", Objects.requireNonNull(stored.get("changed")).revision());
    }

    @Test
    void comparesUnchangedItemsAndGrantsWithinTheSync() {
        for (String id : List.of("a", "b", "c")) stored.put(id, note(id, "first", "opaque"));
        page(FIRST, Optional.empty(), "a", "b", "c");
        page(SECOND, Optional.empty());
        answers.put("a", new Found<>("a", note("a", "first", "opaque")));
        answers.put("b", new Found<>("b", note("b", "first", "edited")));
        answers.put("c", new SyncRun.Refused<>("c"));
        var result = run(FIRST, SECOND)
                .execute(examples.sync(), Instant.EPOCH, key -> Optional.ofNullable(stored.get(key.id())));
        assertEquals(
                Map.of(
                        new SyncRun.Candidate("notes", "a", 7), SyncRun.Comparison.MATCH,
                        new SyncRun.Candidate("notes", "b", 7), SyncRun.Comparison.CONTENT_CHANGED,
                        new SyncRun.Candidate("notes", "c", 7), SyncRun.Comparison.ACCESS_CHANGED),
                result.results());
    }

    @Test
    void ignoresASampleReplacedDuringTheRemoteRead() {
        seed("a", "first");
        page(FIRST, Optional.empty(), "a");
        page(SECOND, Optional.empty());
        answers.put("a", new Gone<>("a"));
        duringLookup = () -> stored.remove("a");
        var result = run(FIRST, SECOND)
                .execute(examples.sync(), Instant.EPOCH, key -> Optional.ofNullable(stored.get(key.id())));
        assertTrue(result.results().isEmpty());
    }

    @Test
    void checksTheServerAtEverySyncWithoutAnEvent() {
        var sync = examples.sync();
        page(FIRST, Optional.empty(), "new");
        page(SECOND, Optional.empty());
        sync.sync(run(FIRST, SECOND));
        assertEquals(Set.of("new"), stored.keySet());

        server = new Notebook.ServerInfo("2", false);
        var stopped = run(FIRST, SECOND);
        var failure = assertThrows(IllegalStateException.class, () -> sync.sync(stopped));
        assertEquals("Server cannot list notes", failure.getMessage());
        assertFalse(stopped.itemType("notes").listing("first", "notes").isComplete());
        assertEquals(Set.of("new"), stored.keySet());
        assertTrue(receipts.isEmpty());
    }

    @Test
    void aCursorCycleNeverProvesCompletion() {
        seed("a", "first");
        page(FIRST, Optional.of("again"));
        page(FIRST, Optional.of("again"));
        var run = run(FIRST).itemType("notes");
        var listing = run.listing("first", "notes");
        listing.fetchNextPage();
        assertThrows(IllegalStateException.class, listing::fetchNextPage);
        assertTrue(run.missing("first").isEmpty());
    }

    private final Transaction transaction = work -> transactions.commit(VERSION, () -> {
        var before = Set.copyOf(receipts);
        int count = changes;
        inTransaction = true;
        try {
            work.run();
            if (stopBeforeCommit) throw new IllegalStateException("Stop before commit");
            return true;
        } catch (RuntimeException failure) {
            receipts.clear();
            receipts.addAll(before);
            changes = count;
            throw failure;
        } finally {
            inTransaction = false;
        }
    });

    @Test
    void verifiesTheCurrentEnvelopeBeforeDecodingIt() throws Exception {
        var key = new SecretKeySpec(new byte[32], "HmacSHA256");
        var bytes = "a".getBytes(StandardCharsets.UTF_8);
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        var signature = HexFormat.of().formatHex(mac.doFinal(bytes));
        var storedEvents = new ArrayList<Delivery<String>>();
        var inbox = new Inbox<String>(transaction, Optional.empty(), storedEvents::add);
        var headers = Map.of("Notebook-Signature", signature, "Notebook-Delivery", "one");
        inbox.webhook(
                RECEIVER, Notebook.WEBHOOK, key, headers, bytes, body -> new String(body, StandardCharsets.UTF_8));
        bytes[0] = 'b';
        assertThrows(
                SecurityException.class,
                () -> inbox.webhook(
                        RECEIVER,
                        Notebook.WEBHOOK,
                        key,
                        headers,
                        bytes,
                        body -> fail("An unverified body reached the decoder")));
        assertEquals(List.of(new Delivery<>(RECEIVER, "one", "a")), storedEvents);
    }

    @Test
    void admissionChecksTheReceivingConnectionInTheStoringTransaction() {
        var storedEvents = new ArrayList<Delivery<String>>();
        EventAdmission<String> consent = (receiver, body) -> {
            assertTrue(inTransaction);
            if (!receiver.equals(RECEIVER)) return new Admission.Discard<>();
            return new Admission.Reduced<>("id");
        };
        var inbox = new Inbox<>(transaction, Optional.of(consent), event -> {
            assertTrue(inTransaction);
            storedEvents.add(event);
        });
        inbox.fromAuthenticatedStream(new Receiver(1, 2), "one", "sensitive");
        inbox.fromAuthenticatedStream(RECEIVER, "one", "sensitive");
        assertEquals(List.of(new Delivery<>(RECEIVER, "one", "id")), storedEvents);
        assertThrows(
                SecurityException.class,
                () -> Events.dispatch(
                        new Delivery<>(new Receiver(1, 2), "one", "id"),
                        client,
                        transaction,
                        receipts::add,
                        examples.handler()));
    }

    @Test
    void rollbackAndRedeliveryDoNotRepeatANonIdempotentChange() {
        var delivery = new Delivery<>(RECEIVER, "one", "a");
        var held = new ArrayList<Step>();
        EventHandler<String> increment = (event, steps) -> steps.write("increment", step -> {
            assertTrue(inTransaction);
            step.requireActive();
            held.add(step);
            changes++;
        });
        stopBeforeCommit = true;
        assertThrows(
                IllegalStateException.class,
                () -> Events.dispatch(delivery, client, transaction, receipts::add, increment));
        assertEquals(0, changes);
        assertTrue(receipts.isEmpty());
        stopBeforeCommit = false;
        Events.dispatch(delivery, client, transaction, receipts::add, increment);
        Events.dispatch(delivery, client, transaction, receipts::add, increment);
        assertEquals(1, changes);
        assertEquals(Set.of(new Receipt(RECEIVER, "one", "increment")), receipts);
        for (var step : held) assertThrows(IllegalStateException.class, step::requireActive);
    }

    @Test
    void aDelayedDeletionCannotRemoveANewerSave() {
        seed("a", "first");
        answers.put("a", new Gone<>("a"));
        duringLookup = () -> stored.put("a", note("a", "second", "new"));
        Events.dispatch(new Delivery<>(RECEIVER, "one", "a"), client, transaction, receipts::add, examples.handler());
        assertEquals("new", Objects.requireNonNull(stored.get("a")).revision());
        duringLookup = () -> {};
        Events.dispatch(new Delivery<>(RECEIVER, "two", "a"), client, transaction, receipts::add, examples.handler());
        assertTrue(stored.isEmpty());
    }
}
