package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.ExampleNotes;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Notebook.Visibility;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("unit")
class ItemReadsTest {
    private final AtomicReference<ItemAccess<Visibility>> held = new AtomicReference<>();
    private final AtomicLong credential = new AtomicLong();
    private final AtomicLong checks = new AtomicLong();
    private final Request request = new Request("read", Set.of("body"));

    private final ItemReads.Grants grants = new ItemReads.Grants() {
        @Override
        public Reader check(Request request) {
            return new Reader(
                    1, 1, 1, "https://notebook.example", new ConnectionVersion(1, credential.get()), Set.of("me"));
        }

        @Override
        public Optional<Set<String>> liveRestriction(Reader reader, Request request) {
            return Optional.of(checks.getAndIncrement() == 0 ? Set.of("a", "foreign") : Set.of());
        }
    };

    private final ItemReads.Source<String, String, Visibility> rows = new ItemReads.Source<>() {
        @Override
        public List<String> list(ItemAccess<Visibility> access, int offset, int limit) {
            held.set(access);
            assertEquals("me", access.parameters().subject());
            return List.of("a", "b").stream()
                    .filter(access.permitted().orElseThrow()::contains)
                    .skip(offset)
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<String> evidence(ItemAccess<Visibility> access, ItemReads.Snapshot snapshot) {
            return get(access, snapshot.item());
        }

        @Override
        public long count(ItemAccess<Visibility> access) {
            return list(access, 0, 10).size();
        }

        @Override
        public Optional<String> get(ItemAccess<Visibility> access, String id) {
            return list(access, 0, 10).stream().filter(id::equals).findFirst();
        }
    };

    private static final AccessRule<Visibility> RULE = ExampleNotes.rule(new DriverManagerDataSource());

    @Test
    void refusesParametersForAnotherWorkspaceBeforeTheQuery() {
        var reads = new ItemReads<>(grants, (reader, request) -> new Visibility(2L, 1L, 1L, "me", true), rows);
        assertThrows(SecurityException.class, () -> reads.count(request));
        assertNull(held.get());
    }

    @Test
    void refusesParametersForAnotherConnectionBeforeTheQuery() {
        var reads = new ItemReads<>(grants, (reader, request) -> new Visibility(1L, 2L, 1L, "me", true), rows);
        assertThrows(SecurityException.class, () -> reads.count(request));
        assertNull(held.get());
    }

    @Test
    void neverReusesALivePermission() {
        var reads = new ItemReads<>(grants, RULE, rows);
        assertEquals(List.of("a"), reads.list(request, 0, 10));
        assertEquals(0, reads.count(request));
        assertTrue(reads.get(request, "a").isEmpty());
        assertEquals(3, checks.get());
    }

    @Test
    void refusesTheAnswerIfTheConnectionChangedDuringALiveCheck() {
        var revoking = new ItemReads.Grants() {
            @Override
            public Reader check(Request request) {
                return grants.check(request);
            }

            @Override
            public Optional<Set<String>> liveRestriction(Reader reader, Request request) {
                credential.incrementAndGet();
                return Optional.of(Set.of("a"));
            }
        };
        var reads = new ItemReads<>(revoking, RULE, rows);
        assertThrows(SecurityException.class, () -> reads.get(request, "a"));
    }

    @Test
    void onlyWorkCanSupplyAccessToNotebookContent() {
        var source = ExampleNotes.source(new DriverManagerDataSource());
        assertFalse(Modifier.isPublic(source.getClass().getModifiers()));
        var reads = new ItemReads<>(grants, RULE, rows);
        reads.get(request, "a");
        assertThrows(IllegalStateException.class, () -> source.get(held.get(), "a"));
        for (var method : ItemReads.Source.class.getDeclaredMethods()) {
            assertEquals(ItemAccess.class, method.getParameterTypes()[0], method.toString());
        }
        for (var method : ItemReads.class.getDeclaredMethods()) {
            if (method.getName().equals("evidence")) assertEquals(2, method.getParameterCount());
        }
        assertEquals(0, ItemAccess.class.getConstructors().length);
    }
}
