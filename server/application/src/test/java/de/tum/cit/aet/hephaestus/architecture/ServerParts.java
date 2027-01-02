package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Each part can use the parts to its left and the peers that it names after a plus sign. */
record ServerParts(Map<String, Map<String, Set<String>>> parts, Map<String, Set<String>> allowed, Set<String> entries) {
    /** A top-level class, or the table of a trigger or a foreign key, that uses another class or table. */
    record Use(String user, String used) implements Comparable<Use> {
        @Override
        public int compareTo(Use other) {
            return (user + " " + used).compareTo(other.user + " " + other.used);
        }
    }

    /** Values in TableOwners can name the module, a package, or the class that maps a table. */
    Optional<String> ownerOf(String type) {
        if (!type.startsWith(BASE_PACKAGE + ".")) return Optional.empty();
        String module = type.substring(BASE_PACKAGE.length() + 1).split("\\.", 2)[0];
        return Optional.of(module).filter(allowed::containsKey);
    }

    /** Platform has a separate rule for its stores and the tables it may reach. */
    Optional<String> moduleOf(String type) {
        return ownerOf(type).filter(owner -> !owner.equals("platform"));
    }

    boolean isBelow(String lower, String higher) {
        return allowed.getOrDefault(higher, Set.of()).contains(lower);
    }

    static ServerParts read() throws IOException {
        return parse(Files.readAllLines(Path.of("src/test/resources/architecture/target-modules.tsv")));
    }

    static ServerParts parse(List<String> lines) {
        var ranks = new HashMap<String, Map<String, Set<String>>>();
        var entries = new HashSet<String>();
        var allowed = new HashMap<String, Set<String>>();
        for (String line : lines) {
            if (line.startsWith("# entry\t")) entries.add(line.substring("# entry\t".length()));
            if (!line.startsWith("# server\t")) continue;
            var row = line.split("\t", -1);
            if (row.length != 4 || ranks.containsKey(row[1])) throw new IllegalStateException(line);
            var uses = row[3].equals("-") ? Set.<String>of() : Set.of(row[3].split(" "));
            if (!allowed.keySet().containsAll(uses)) throw new IllegalStateException(line);
            allowed.put(row[1], uses);
            var order = new HashMap<String, Set<String>>();
            for (String peers : row[2].split(" ", -1)) {
                var lower = Set.copyOf(order.keySet());
                for (String spec : peers.split(",", -1)) {
                    String[] names = spec.split("\\+", -1);
                    var dependencies = new HashSet<>(lower);
                    for (int i = 1; i < names.length; i++) {
                        if (!order.containsKey(names[i]) || !dependencies.add(names[i]))
                            throw new IllegalStateException(line);
                    }
                    if (names[0].isBlank() || order.put(names[0], dependencies) != null)
                        throw new IllegalStateException(line);
                }
            }
            ranks.put(row[1], order);
        }
        if (ranks.isEmpty()) throw new IllegalStateException("Missing server modules");
        return new ServerParts(ranks, allowed, entries);
    }

    Set<String> misplaced() throws IOException {
        var root = Path.of("src/main/java", BASE_PACKAGE.replace('.', '/'));
        try (var files = Files.walk(root)) {
            return misplaced(
                    files.filter(Files::isRegularFile).map(root::relativize).toList());
        }
    }

    Set<String> misplaced(List<Path> files) {
        var misplaced = new HashSet<String>();
        var missing = new HashSet<>(entries);
        for (Path path : files) {
            if (path.getNameCount() < 2 || !path.toString().endsWith(".java")) continue;
            var module = path.getName(0).toString();
            var part = path.getName(1).toString();
            if (path.getNameCount() == 2) {
                if (part.equals("package-info.java") || missing.remove(module + "/" + part)) continue;
                throw new IllegalStateException("Class at module root: " + path);
            }
            if (!parts.containsKey(module)) throw new IllegalStateException("Unknown module: " + path);
            if (!parts.get(module).containsKey(part)) misplaced.add("folder " + module + "/" + part);
        }
        if (!missing.isEmpty()) throw new IllegalStateException("Remove missing module entries: " + missing);
        return misplaced;
    }

    boolean refuses(Use use) {
        String prefix = BASE_PACKAGE + ".";
        if (!use.user().startsWith(prefix) || !use.used().startsWith(prefix)) return false;
        String[] user = use.user().substring(prefix.length()).split("\\.", -1);
        String[] used = use.used().substring(prefix.length()).split("\\.", -1);
        if (user.length < 2 || used.length < 2) return false;
        if (!user[0].equals(used[0]) && !isBelow(used[0], user[0])) return true;
        if (used.length >= 5 && used[0].equals("context") && used[1].equals("integrations")) {
            if (user.length < 5 || !user[0].equals("context") || !user[1].equals("integrations")) return true;
            if (!user[2].equals(used[2])) {
                return !used[2].equals("git") || !Set.of("github", "gitlab").contains(user[2]);
            }
            if (user[3].equals("declaration")) return false;
            return used[3].equals("declaration") || refuses("context", user[3], used[3]);
        }
        return user.length >= 3 && used.length >= 3 && user[0].equals(used[0]) && refuses(user[0], user[1], used[1]);
    }

    private boolean refuses(String module, String user, String used) {
        if (user.equals(used)) return false;
        var order = parts.getOrDefault(module, Map.of());
        // Until both packages have a part, a dependency between them has no approved direction.
        return !order.getOrDefault(user, Set.of()).contains(used);
    }

    static String line(Use use) {
        int start = BASE_PACKAGE.length() + 1;
        return use.user().substring(start) + " -> " + use.used().substring(start);
    }
}
