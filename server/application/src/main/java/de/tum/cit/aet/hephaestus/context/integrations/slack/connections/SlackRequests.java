package de.tum.cit.aet.hephaestus.context.integrations.slack.connections;

import com.slack.api.model.Message;
import com.slack.api.model.block.LayoutBlock;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.WritePermit;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public final class SlackRequests {
    private SlackRequests() {}

    public static final Read<Receiver, Server> AUTH = new Read<>("auth.test");
    public static final Read<ChannelThread, List<Message>> REPLIES = new Read<>("conversations.replies");
    public static final Set<Read<?, ?>> READS = Set.of(AUTH, REPLIES);
    public static final Change<Write, Result> POST = new Change<>("chat.postMessage");
    public static final Change<Write, Result> START = new Change<>("chat.postMessage");
    public static final Change<Write, Result> EDIT = new Change<>("chat.update");
    public static final Change<Write, Result> DELETE = new Change<>("chat.delete");
    public static final Change<Write, Result> REACT = new Change<>("reactions.add");
    public static final Change<Write, Result> UNREACT = new Change<>("reactions.remove");

    public sealed interface Destination permits ChannelThread, Channel, Direct, Member {
        String channel();

        @Nullable
        String root();
    }

    /** A direct message stays at the top level unless the person wrote in a thread. */
    public record Direct(String channel, @Nullable String root) implements Destination {
        public Direct {
            if (!channel.matches("D[A-Z0-9]{1,31}") || (root != null && !root.matches("[0-9]{10}[.][0-9]{6}")))
                throw new IllegalArgumentException("Invalid Slack direct message");
        }
    }

    /** Slack accepts a member ID to open that person's direct channel. */
    public record Member(String channel) implements Destination {
        public Member {
            if (!channel.matches("[UW][A-Z0-9]{1,31}")) throw new IllegalArgumentException("Invalid Slack member");
        }

        @Override
        public @Nullable String root() {
            return null;
        }
    }

    /** @param broadcast whether the channel shows a reply to this thread too */
    public record ChannelThread(String channel, String root, boolean broadcast) implements Destination {
        public ChannelThread(String channel, String root) {
            this(channel, root, false);
        }

        public ChannelThread {
            if (!channel.matches("[CG][A-Z0-9]{1,31}") || !root.matches("[0-9]{10}[.][0-9]{6}"))
                throw new IllegalArgumentException("Invalid Slack thread");
        }
    }

    /** A new message outside every thread. */
    public record Channel(String channel) implements Destination {
        public Channel {
            if (!channel.matches("[CG][A-Z0-9]{1,31}")) throw new IllegalArgumentException("Invalid Slack channel");
        }

        @Override
        public @Nullable String root() {
            return null;
        }
    }

    public record Write(
            Destination thread,
            String stamp,
            String value,
            String marker,
            List<LayoutBlock> blocks,
            WritePermit permit) {
        public Write(Destination thread, String stamp, String value, String marker, WritePermit permit) {
            this(thread, stamp, value, marker, List.of(), permit);
        }

        @Override
        public String toString() {
            return "Slack write";
        }
    }

    public record Result(boolean accepted, String stamp, String channel) {}
}
