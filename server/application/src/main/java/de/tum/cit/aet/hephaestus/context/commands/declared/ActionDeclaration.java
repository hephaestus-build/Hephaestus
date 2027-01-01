package de.tum.cit.aet.hephaestus.context.commands.declared;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One action that a tool offers, as its integration declares it ({@link ToolActions}). Sessions, the app and MCP get
 * the declared actions as tools. No other code names an action or lists the allowed ones.
 *
 * @param name the stable name, unique in the tool. Two tools can declare one name, each with its native form
 * @param nativeName how the tool names the action
 * @param words what the action does, in one sentence, for the session that is offered it and for the settings page
 * @param on the work or place and its native part
 * @param as the accounts that can act
 * @param asked who asks for the action, what switches it on, and who carries it out
 * @param inputs what the caller supplies
 * @param needs what the tool must grant to the acting account, in the tool's words
 * @param change how the action is edited, removed or undone afterwards
 * @param proof how Hephaestus finds out that the action happened, and whether a second send changes anything
 * @param landsWithin the time after the last try after which the tool accepts the call no more, as the tool documents it.
 *     Null when the tool gives no such bound: then only the proof tells what a try did. The time that Hephaestus waits
 *     for an answer is no such bound
 * @param answeredBy the handlers of this tool whose event is the answer to the action; empty when only the lookup proves
 *     it
 * @param outcome how the outcome looks in the tool
 */
public record ActionDeclaration(
        ActionName name,
        String nativeName,
        String words,
        On on,
        Set<Account> as,
        Asked asked,
        List<Input> inputs,
        Set<String> needs,
        Change change,
        Proof proof,
        @Nullable Duration landsWithin,
        Set<String> answeredBy,
        String outcome) {

    public ActionDeclaration {
        Objects.requireNonNull(name);
        Objects.requireNonNull(on);
        Objects.requireNonNull(asked);
        Objects.requireNonNull(change);
        Objects.requireNonNull(proof);
        as = Set.copyOf(as);
        inputs = List.copyOf(inputs);
        needs = Set.copyOf(needs);
        answeredBy = Set.copyOf(answeredBy);
        if (nativeName.isBlank() || words.isBlank() || outcome.isBlank())
            throw new IllegalArgumentException(name + " needs its native name, its words and its outcome");
        if (landsWithin != null && !landsWithin.isPositive())
            throw new IllegalArgumentException(name + " needs a positive time in which a call can land");
        if (as.isEmpty()) throw new IllegalArgumentException(name + " needs an account that acts");
        if (inputs.stream().map(Input::name).distinct().count() != inputs.size())
            throw new IllegalArgumentException(name + " declares an input twice");
    }

    /** The account that acts in the tool. */
    public enum Account {
        /** The account of the workspace's connection, such as the bot of an app. */
        APP,
        /** The person, with the access that they gave. */
        PERSON
    }

    /** Who asks for an action, what switches it on, and who carries it out. */
    public sealed interface Asked {
        /**
         * A session, the app or MCP proposes the action as a tool call, and the workspace switches it on or off.
         *
         * @param byDefault what holds in a workspace that has no setting for the action. The settings page shows it
         * @param performer the code of the integration that talks to the tool
         */
        record BySession(Default byDefault, ActionPerformer performer) implements Asked {
            public BySession {
                Objects.requireNonNull(byDefault);
                Objects.requireNonNull(performer);
            }
        }

        /**
         * Only the server asks for the action, for example as the fixed answer to a command or as a step of a setup.
         * An outbox adapter of its own carries out the name.
         *
         * @param under what switches it on, in words, because the setting of the actions does not
         */
        record ByServer(String under) implements Asked {
            public ByServer {
                if (under.isBlank()) throw new IllegalArgumentException("Say what switches the action on");
            }
        }
    }

    public enum Default {
        ON,
        OFF
    }

    /** How Hephaestus finds out that an action happened when the answer of the tool did not arrive. */
    public sealed interface Proof {
        /** Whether a second send of the same action changes nothing in the tool. */
        boolean repeatSafe();

        /** Whether a complete read that does not find the action proves that it did not happen. */
        default boolean absenceProvable() {
            return false;
        }

        /**
         * The written text carries the key of the action, and a read of the place finds it. A second send writes a
         * second text. A person can delete the text, so a read that does not find it proves nothing.
         */
        record Marker() implements Proof {
            @Override
            public boolean repeatSafe() {
                return false;
            }
        }

        /** Hephaestus knows the id of what it writes before it sends, and the tool answers for that id. A person can
         * delete or change it, so a read that does not find what was written proves nothing. */
        record NativeId(boolean repeatSafe) implements Proof {}

        /** The action sets a state, and a read of that state proves it or its absence. */
        record State(boolean repeatSafe) implements Proof {
            @Override
            public boolean absenceProvable() {
                return true;
            }
        }

        /** The tool offers no read. The action is sent at most once, and an unknown outcome stays unknown. */
        record None() implements Proof {
            @Override
            public boolean repeatSafe() {
                return false;
            }
        }
    }

    /**
     * The work or place of an action.
     *
     * @param kinds the kinds of work or place, as the item kinds of Hephaestus name them
     * @param part the native part that the action addresses, in the tool's words, such as "review thread"
     * @param whose whether the action addresses only what the acting account wrote
     */
    public record On(Set<String> kinds, String part, Whose whose) {
        public On {
            kinds = Set.copyOf(kinds);
            Objects.requireNonNull(whose);
            if (kinds.isEmpty() || kinds.stream().anyMatch(String::isBlank) || part.isBlank())
                throw new IllegalArgumentException("An action names its kinds of work and its native part");
        }
    }

    public enum Whose {
        /** Only what the acting account wrote itself. */
        OWN,
        /** Any part that the account can reach. */
        ANY
    }

    /**
     * One input of an action.
     *
     * @param name the name of the argument
     * @param type what the value is
     * @param required whether a call without it is refused
     * @param words what the value means, for the session
     * @param values the permitted values of a {@link Type#CHOICE}; empty for any other type
     */
    public record Input(String name, Type type, boolean required, String words, List<String> values) {
        public Input {
            Objects.requireNonNull(type);
            values = List.copyOf(values);
            if (!name.matches("[a-z][a-zA-Z0-9]*") || words.isBlank())
                throw new IllegalArgumentException("An input needs a name and its words");
            if ((type == Type.CHOICE) == values.isEmpty())
                throw new IllegalArgumentException("Exactly a choice lists its values");
        }

        public static Input text(String name, String words) {
            return new Input(name, Type.TEXT, true, words, List.of());
        }

        public static Input part(String name, String words) {
            return new Input(name, Type.PART, true, words, List.of());
        }

        public static Input own(String name, String words) {
            return new Input(name, Type.OWN, true, words, List.of());
        }

        public static Input choice(String name, String words, List<String> values) {
            return new Input(name, Type.CHOICE, true, words, values);
        }

        /** A list of {@link ActionNote}, as JSON. */
        public static Input notes(String name, String words) {
            return new Input(name, Type.NOTES, true, words, List.of());
        }

        /** The same input, which a call can leave out. */
        public Input optional() {
            return new Input(name, type, false, words, values);
        }

        public enum Type {
            /** Text that the tool shows. */
            TEXT,
            /** Texts on places in the files of the work: the JSON text of a list of {@link ActionNote}. */
            NOTES,
            /** A native part of the work, by the reference that a read of the work gave. */
            PART,
            /** An earlier action of Hephaestus on the same work, by its key. */
            OWN,
            /** One of the listed values. */
            CHOICE
        }
    }

    /**
     * What can be done about an action afterwards. Each name is an action that the same tool declares.
     *
     * @param edit the action that changes what this one wrote; null when the tool offers none
     * @param remove the action that takes it away; null when the tool offers none
     * @param undo the action that restores the state before it; null when there is none
     */
    public record Change(
            @Nullable ActionName edit,
            @Nullable ActionName remove,
            @Nullable ActionName undo) {
        public static final Change NONE = new Change(null, null, null);

        public static Change undoneBy(String action) {
            return new Change(null, null, new ActionName(action));
        }

        public static Change of(@Nullable String edit, @Nullable String remove) {
            return new Change(
                    edit == null ? null : new ActionName(edit), remove == null ? null : new ActionName(remove), null);
        }
    }
}
