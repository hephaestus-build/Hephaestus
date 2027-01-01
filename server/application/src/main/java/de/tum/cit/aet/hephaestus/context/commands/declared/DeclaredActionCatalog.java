package de.tum.cit.aet.hephaestus.context.commands.declared;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Asked;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Every action that an integration of this build declares. It is built once at the server's start, and the start fails
 * when the declarations contradict each other or {@linkplain #requireAdapters the outbox}, so that a wrong declaration
 * does not wait for the first session that is offered it.
 */
public final class DeclaredActionCatalog {
    /** The first part of the delivery key of a declared action. A text that the action writes carries the key. */
    static final String KEY_PREFIX = "act";

    /** One declared action of one tool. */
    public record Declared(IntegrationKind tool, ActionDeclaration declaration) {
        public ActionName name() {
            return declaration.name();
        }
    }

    private record Key(IntegrationKind tool, ActionName name) {}

    private final Map<Key, Declared> declared;
    private final Map<ActionName, ActionKind> kinds;

    /** @throws IllegalStateException with every contradiction between the declarations */
    public DeclaredActionCatalog(Collection<? extends ToolActions> tools) {
        List<String> violations = new ArrayList<>();
        Map<Key, Declared> all = new HashMap<>();
        Set<IntegrationKind> seen = new HashSet<>();
        for (ToolActions tool : tools) {
            if (!seen.add(tool.tool())) violations.add("Two beans declare the actions of " + tool.tool());
            Set<ActionName> names = new HashSet<>();
            for (ActionDeclaration declaration : tool.actions()) names.add(declaration.name());
            for (ActionDeclaration declaration : tool.actions()) {
                if (all.put(new Key(tool.tool(), declaration.name()), new Declared(tool.tool(), declaration)) != null)
                    violations.add(tool.tool() + " declares " + declaration.name() + " twice");
                check(tool.tool(), declaration, names, violations);
            }
        }
        Map<ActionName, ActionKind> performed = new HashMap<>();
        for (Declared action : all.values()) {
            if (!(action.declaration().asked() instanceof Asked.BySession)) continue;
            ActionKind kind = kind(action.declaration());
            ActionKind other = performed.putIfAbsent(action.name(), kind);
            if (other != null && !sameRule(other, kind))
                violations.add(action.name() + " of " + action.tool()
                        + " is proved in another way than the same name of another tool. Choose another name");
        }
        kinds = Map.copyOf(performed);
        refuse(violations);
        declared = Map.copyOf(all);
    }

    /**
     * Compares the declarations with the outbox. It is a step of its own, because an adapter can need a service that
     * itself proposes declared actions.
     *
     * @param carried the names that an outbox adapter of its own carries out
     * @param enabled the tools that this instance turns on. A tool that is off can leave out its adapters
     * @throws IllegalStateException with every contradiction
     */
    void requireAdapters(Set<ActionName> carried, Predicate<IntegrationKind> enabled) {
        List<String> violations = new ArrayList<>();
        for (Declared action : all()) {
            boolean own = carried.contains(action.name());
            switch (action.declaration().asked()) {
                case Asked.BySession _ -> {
                    if (own)
                        violations.add(action.name() + " of " + action.tool()
                                + " has a performer, but an outbox adapter of its own carries out the name");
                }
                case Asked.ByServer _ -> {
                    if (!own && enabled.test(action.tool()))
                        violations.add("No outbox adapter carries out " + action.name() + " of " + action.tool());
                }
            }
        }
        refuse(violations);
    }

    private static void refuse(List<String> violations) {
        if (!violations.isEmpty())
            throw new IllegalStateException("The declared actions contradict each other or the outbox:\n  - "
                    + String.join("\n  - ", violations));
    }

    private static void check(
            IntegrationKind tool, ActionDeclaration declaration, Set<ActionName> names, List<String> violations) {
        String action = declaration.name() + " of " + tool;
        if (declaration.inputs().stream()
                        .filter(input -> input.type() == ActionDeclaration.Input.Type.OWN)
                        .count()
                > 1) violations.add(action + " addresses more than one earlier action");
        var change = declaration.change();
        Stream.of(change.edit(), change.remove(), change.undo())
                .filter(name -> name != null && !names.contains(name))
                .forEach(name -> violations.add(action + " names " + name + ", which " + tool + " does not declare"));
    }

    public Optional<Declared> find(IntegrationKind tool, ActionName name) {
        return Optional.ofNullable(declared.get(new Key(tool, name)));
    }

    /** The actions of one tool, by name. */
    public List<Declared> of(IntegrationKind tool) {
        return declared.values().stream()
                .filter(action -> action.tool().equals(tool))
                .sorted((a, b) -> a.name().compareTo(b.name()))
                .toList();
    }

    /** Every declared action, by tool and name. */
    public List<Declared> all() {
        return declared.values().stream()
                .sorted((a, b) -> a.tool().equals(b.tool())
                        ? a.name().compareTo(b.name())
                        : a.tool().compareTo(b.tool()))
                .toList();
    }

    /** The action of a stored tool name and action name. Empty when this release does not declare it. */
    public Optional<Declared> find(String tool, String name) {
        return declared.values().stream()
                .filter(action -> action.tool().name().equals(tool)
                        && action.name().value().equals(name))
                .findFirst();
    }

    /**
     * The outbox kind of every name that a performer carries out in some tool. The name of the kind is the name of
     * the action, so an outbox row stores the declared name.
     */
    public Map<ActionName, ActionKind> kinds() {
        return kinds;
    }

    /**
     * How the outbox treats an action with this proof. An action that the tool cannot show again is sent at most once.
     * An action with a readback reads before it writes again, and only a state that a complete read does not find
     * proves that nothing was written.
     */
    private static ActionKind kind(ActionDeclaration declaration) {
        String name = declaration.name().value();
        if (declaration.proof() instanceof ActionDeclaration.Proof.None) return ActionKind.atMostOnce(name, KEY_PREFIX);
        ActionKind kind = ActionKind.readBack(name, KEY_PREFIX, RestoreScopeRule.SOURCE_TIME);
        return declaration.proof().absenceProvable() ? kind.absenceProvesNoWrite() : kind;
    }

    private static boolean sameRule(ActionKind one, ActionKind other) {
        return one.atMostOnce() == other.atMostOnce() && one.sameAbsence(other);
    }
}
