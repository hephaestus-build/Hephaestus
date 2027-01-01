package de.tum.cit.aet.hephaestus.connections.integrations.slack;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import java.util.List;
import java.util.Set;

public final class SlackRequests {
    private SlackRequests() {}

    public static final Read<Receiver, Server> AUTH = new Read<>("auth.test");
    public static final Read<ChannelThread, List<Message>> REPLIES = new Read<>("conversations.replies");
    public static final Set<Read<?, ?>> READS = Set.of(AUTH, REPLIES);
    public static final Change<Write, Result> POST = new Change<>("chat.postMessage");
    public static final Change<Write, Result> EDIT = new Change<>("chat.update");
    public static final Change<Write, Result> DELETE = new Change<>("chat.delete");
    public static final Change<Write, Result> REACT = new Change<>("reactions.add");
    public static final Change<Write, Result> UNREACT = new Change<>("reactions.remove");

    public record ChannelThread(String channel, String root) {
        public ChannelThread {
            if (!channel.matches("[CG][A-Z0-9]{1,31}") || !root.matches("[0-9]{10}[.][0-9]{6}"))
                throw new IllegalArgumentException("Invalid Slack thread");
        }
    }

    public record Write(ChannelThread thread, String stamp, String value, String marker, ProviderWriteGuard guard) {
        @Override
        public String toString() {
            return "Slack write";
        }
    }

    public record Result(boolean accepted, String stamp) {}
}
