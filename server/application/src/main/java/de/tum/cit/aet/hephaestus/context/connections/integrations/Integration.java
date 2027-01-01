package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import org.springframework.modulith.NamedInterface;

/** Provider code supplies native operations. The core supplies the receiving connection and the reader. */
@NamedInterface(name = "integrations", propagate = false)
public record Integration<T, P, E, A extends AccessParameters>(
        Connect connect, Read<T, P, A> read, AccessRule<A> access, Listen<E> listen, List<Act<?>> actions)
        implements ActionDispatcher.Provider {
    public Integration {
        Objects.requireNonNull(connect);
        Objects.requireNonNull(read);
        Objects.requireNonNull(access, "An integration must supply its access rule");
        Objects.requireNonNull(listen);
        actions = List.copyOf(actions);
        if (actions.stream().map(a -> a.binding().name()).distinct().count() != actions.size())
            throw new IllegalArgumentException("Declare each action once");
        if (actions.stream().map(Act::operation).distinct().count() != actions.size())
            throw new IllegalArgumentException("Declare only one binding per operation");
    }

    @Override
    public String provider() {
        return connect.provider();
    }

    @Override
    public Set<Operation> supported(ConnectionClient client) {
        return connect.inspect(client).supported();
    }

    @Override
    public Optional<State> current(ConnectionClient client, String item, Optional<String> thread) {
        return read.current(client, item, thread);
    }

    @NamedInterface(name = "spi", propagate = false)
    public interface Connect {
        String provider();

        Server inspect(ConnectionClient client);

        Set<Requests.Read<?, ?>> reads();
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Server(
            URI origin, Optional<String> version, String subject, Set<String> permissions, Set<Operation> supported) {
        public Server {
            permissions = Set.copyOf(permissions);
            supported = Set.copyOf(supported);
        }
    }

    @NamedInterface(name = "spi", propagate = false)
    public interface Read<T, P, A extends AccessParameters>
            extends IntegrationSync<T, P>, ItemReads.Source<ItemContent, ItemContent, A>, ItemContent.Links<A> {
        ItemParts<A> parts();

        /** Empty when access or the item is gone. Check the native audience and conversation before sending. */
        Optional<State> current(ConnectionClient client, String item, Optional<String> thread);
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record State(ProviderVersion version, String audience, String lastMessage, String threadState) {}

    @NamedInterface(name = "spi", propagate = false)
    public interface Listen<E> {
        Set<Observation.Kind> reports();

        List<Observation> translate(E verified);

        /** Read the text of one direct message from the verified delivery only when its recipient is known. */
        default Observation.DirectInput direct(E verified, Observation message) {
            throw new IllegalStateException("An integration that reports direct messages must supply their text");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    @Schema(name = "ConnectionActionType", description = "Something that Hephaestus can do in a connected tool")
    public enum Operation {
        COMMENT(ActionInput.Comment.class),
        REPLY(ActionInput.Reply.class),
        REACT(ActionInput.React.class),
        EDIT(ActionInput.Edit.class),
        RESOLVE(ActionInput.Resolve.class),
        REOPEN(ActionInput.Reopen.class),
        DIRECT_MESSAGE(ActionInput.DirectMessage.class),
        ANNOUNCE(ActionInput.Announce.class);

        private final Class<?> input;

        Operation(Class<?> input) {
            this.input = input;
        }

        public Class<?> input() {
            return input;
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public sealed interface Instructions<T extends ActionHandler.Destination> permits Usage, Start {
        String instructions();

        /** Where else this tool can show a reply than in its thread. */
        default Set<ActionInput.Reach> reach() {
            return Set.of();
        }
    }

    private record Start() implements Instructions<ActionInput.DirectMessage> {
        @Override
        public String instructions() {
            return "Send feedback to the person who allowed direct messages.";
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Usage<T extends ActionHandler.Target>(
            String instructions, BiFunction<ActionInput, State, T> mapping, Set<ActionInput.Reach> reach)
            implements Instructions<T> {
        public Usage(String instructions, BiFunction<ActionInput, State, T> mapping) {
            this(instructions, mapping, Set.of());
        }

        public Usage {
            reach = Set.copyOf(reach);
            if (instructions.isBlank()) throw new IllegalArgumentException("Explain when to use this action");
            Objects.requireNonNull(mapping);
        }

        public T target(ActionInput input, State seen) {
            return mapping.apply(input, seen);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Act<T extends ActionHandler.Destination>(
            Operation operation,
            ActionHandler.Binding<T> binding,
            Set<Requests.Change<?, ?>> perform,
            Set<Requests.Change<?, ?>> undo,
            Instructions<T> usage) {
        public static Act<ActionInput.DirectMessage> directMessage(
                ActionHandler.Irreversible<ActionInput.DirectMessage> binding, Set<Requests.Change<?, ?>> perform) {
            return new Act<>(Operation.DIRECT_MESSAGE, binding, perform, Set.of(), new Start());
        }

        public ActionHandler.Target target(ActionInput input, State seen) {
            input.validate();
            if (input instanceof ActionInput.Remove
                    ? undo.isEmpty()
                    : !operation.input().isInstance(input))
                throw new IllegalArgumentException("Wrong input for " + operation);
            if (input instanceof ActionInput.Reply reply
                    && reply.reach() != ActionInput.Reach.THREAD
                    && !usage.reach().contains(reply.reach()))
                throw new IllegalArgumentException("This tool cannot show a reply there");
            if (!(usage instanceof Usage<?> mapping)) throw new IllegalArgumentException("Expected an item action");
            var target = mapping.target(input, seen);
            if (!input.address().item().equals(target.item())
                    || !input.address().thread().equals(target.thread()))
                throw new SecurityException("The provider changed the action address");
            if (input instanceof ActionInput.Edit edit
                    && (!(target instanceof ActionHandler.EditTarget t)
                            || !edit.originalKey().equals(t.originalKey())
                            || !edit.message().equals(t.location())))
                throw new SecurityException("The provider changed the message to edit");
            return target;
        }

        public Act {
            perform = Set.copyOf(perform);
            undo = Set.copyOf(undo);
            Objects.requireNonNull(operation);
            Objects.requireNonNull(usage);
            Objects.requireNonNull(binding);
            if ((operation == Operation.DIRECT_MESSAGE) != (usage instanceof Start)
                    || (usage instanceof Start) != binding.input().equals(ActionInput.DirectMessage.class))
                throw new IllegalArgumentException("Only a direct message can have a person as its destination");
            if (binding.name().isBlank()) throw new IllegalArgumentException("An action needs a name");
            boolean reversible = binding instanceof ActionHandler.ReversibleAction<?>;
            if (perform.isEmpty() || reversible == undo.isEmpty())
                throw new IllegalArgumentException("Declare the requests for the action and each supported undo");
        }
    }
}
