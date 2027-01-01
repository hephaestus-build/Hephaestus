package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog.Store;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** One physical table. Its person roles can have different disclosures and independent erasure receipts. */
public final class IntegrationTable {
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    public enum Owner {
        CONNECTION,
        ITEM,
        CHILD,
        LINK
    }

    public sealed interface Part permits Fields, Custom, IntegrationRows.Role {
        List<String> columns();
    }

    record Fields(boolean shared, List<String> columns) implements Part {}

    record Custom(String reason, List<Store> steps, List<String> columns) implements Part {}

    private final ProviderTable physical;
    private final Owner owner;
    private final List<Part> parts;
    private final Optional<String> selection;

    /** What one role wrote in this table: the step that finds the rows of a person, and the columns of that role. */
    public record Words(Store step, List<String> columns) {}

    IntegrationTable(String table, Owner owner, List<Part> parts) {
        this(ProviderTable.connection(table), owner, parts, Optional.empty());
    }

    private IntegrationTable(ProviderTable physical, Owner owner, List<Part> parts, Optional<String> selection) {
        this.physical = physical;
        this.selection = selection;
        selection.ifPresent(ProviderTable::connection);
        String table = physical.name();
        this.owner = owner;
        this.parts = List.copyOf(parts);
        var claimed = new HashSet<String>();
        for (var part : parts) {
            if (part.columns().isEmpty()) throw new IllegalArgumentException("Empty column group in " + table);
            for (String column : part.columns()) {
                check(column);
                if (!claimed.add(column))
                    throw new IllegalArgumentException("Duplicate treatment: " + table + "." + column);
            }
        }
        if (parts.stream().anyMatch(part -> part instanceof IntegrationRows.Role role && role.delete())
                && parts.size() != 1)
            throw new IllegalArgumentException("Deleting a participant must not remove another role: " + table);
    }

    static void check(String name) {
        if (!NAME.matcher(name).matches())
            throw new IllegalArgumentException("Invalid integration identifier: " + name);
    }

    public String table() {
        return physical.name();
    }

    public ProviderTable physical() {
        return physical;
    }

    public IntegrationTable ownedBy(List<String> key, List<String> ownerColumns) {
        return new IntegrationTable(new ProviderTable(table(), key, ownerColumns), owner, parts, selection);
    }

    /**
     * A place such as a repository belongs to no workspace. The workspaces that use it are in {@code table}, which has
     * the same server and native key.
     */
    public IntegrationTable selectedIn(String table) {
        return new IntegrationTable(physical, owner, parts, Optional.of(table));
    }

    public Optional<String> selection() {
        return selection;
    }

    public Owner owner() {
        return owner;
    }

    List<Part> parts() {
        return parts;
    }

    public static IntegrationTable connection(String table, Part... parts) {
        return new IntegrationTable(table, Owner.CONNECTION, List.of(parts));
    }

    public static IntegrationTable item(String table, Part... parts) {
        return new IntegrationTable(table, Owner.ITEM, List.of(parts));
    }

    public static IntegrationTable child(String table, Part... parts) {
        return new IntegrationTable(table, Owner.CHILD, List.of(parts));
    }

    public static Part internal(String... columns) {
        return new Fields(false, List.of(columns));
    }

    public static Part shared(String... columns) {
        return new Fields(true, List.of(columns));
    }

    public static Part custom(String reason, List<Store> steps, String... columns) {
        if (reason.isBlank() || steps.isEmpty()) throw new IllegalArgumentException("Explain the custom person steps");
        return new Custom(reason, List.copyOf(steps), List.of(columns));
    }

    public Set<String> erasedColumns() {
        var result = new HashSet<String>();
        for (var part : parts) {
            if (part instanceof Fields) continue;
            for (var column : part.columns()) result.add(table() + "." + column);
        }
        return Set.copyOf(result);
    }

    /** A link and a participant have no words: an erasure deletes their row. */
    public List<Words> words() {
        var words = new ArrayList<Words>();
        for (var part : parts) {
            switch (part) {
                case Fields ignored -> {}
                case Custom custom -> custom.steps().forEach(step -> words.add(new Words(step, custom.columns())));
                case IntegrationRows.Role role -> {
                    if (!role.delete()) words.add(new Words(role.store(this), role.columns()));
                }
            }
        }
        return List.copyOf(words);
    }

    List<Store> stores() {
        var stores = new ArrayList<Store>();
        for (var part : parts) {
            switch (part) {
                case Fields ignored -> {}
                case Custom custom -> stores.addAll(custom.steps());
                case IntegrationRows.Role role -> stores.add(role.store(this));
            }
        }
        return List.copyOf(stores);
    }
}
