package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.List;

/** A provider row is identified by its key and reaches its owner through the listed columns. */
public record ProviderTable(String name, List<String> key, List<String> ownerColumns) {
    public ProviderTable {
        var names = name.split("\\.", -1);
        if (names.length != 2 || names[0].equals("public")) throw new IllegalArgumentException(name);
        for (String part : names) IntegrationTable.check(part);
        key = columns(key);
        ownerColumns = columns(ownerColumns);
    }

    private static List<String> columns(List<String> columns) {
        if (columns.isEmpty() || columns.stream().distinct().count() != columns.size())
            throw new IllegalArgumentException("Expected distinct key columns");
        columns.forEach(IntegrationTable::check);
        return List.copyOf(columns);
    }

    public static ProviderTable connection(String name) {
        return new ProviderTable(name, List.of("id"), List.of("workspace_id", "connection_id"));
    }

    public String provider() {
        return name.substring(0, name.indexOf('.'));
    }
}
