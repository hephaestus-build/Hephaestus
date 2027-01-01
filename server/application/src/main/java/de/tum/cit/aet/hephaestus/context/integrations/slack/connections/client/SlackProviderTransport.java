package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client;

import com.slack.api.methods.SlackApiException;
import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests.Result;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests.Write;
import de.tum.cit.aet.hephaestus.platform.egress.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.egress.provider.EgressExemption;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackProviderTransport implements ProviderTransport {
    private final MessageRequests grants;
    private final SlackCalls calls;

    @Override
    public String provider() {
        return "slack";
    }

    @Override
    public Transport bind(
            Receiver receiver,
            long server,
            URI origin,
            String team,
            ConnectionVersion version,
            Set<Operation> allowed,
            Optional<CredentialBundle> credential) {
        var grant = grants.findWithBot(receiver.workspaceId(), receiver.connectionId(), team, ConnectionPurpose.WORK)
                .filter(g -> g.lifecycleGeneration() == version.lifecycle())
                .orElseThrow(SecurityException::new);
        var bot = Objects.requireNonNull(grant.botUserId());
        var principal = new Principal(receiver.workspaceId(), receiver.connectionId(), server, provider(), team, bot);
        return new Bound(principal, receiver, origin, allowed, grant, calls);
    }

    /** The delivery gateway issues a single-use permit. Slack checks it at the last hop. */
    @EgressExempt(EgressExemption.TRANSPORT)
    private record Bound(
            Principal principal,
            Receiver receiver,
            URI origin,
            Set<Operation> allowed,
            MessageGrant grant,
            SlackCalls calls)
            implements Transport {
        @Override
        // The SDK exception can include private message content or a response from the provider.
        @SuppressWarnings({"unchecked", "PMD.PreserveStackTrace"})
        public <Q, R> R read(Read<Q, R> request, Q input) {
            try {
                if (request == SlackRequests.AUTH && receiver.equals(input)) {
                    var response = calls.read(grant, api -> api.authTest(r -> r));
                    if (!response.isOk()
                            || !principal.team().equals(response.getTeamId())
                            || !principal.account().equals(response.getUserId()))
                        throw new SecurityException("Slack did not confirm the team and bot");
                    var scopes = response.getHttpResponseHeaders().entrySet().stream()
                            .filter(e -> "x-oauth-scopes".equalsIgnoreCase(e.getKey()))
                            .flatMap(e -> e.getValue().stream())
                            .flatMap(v -> Arrays.stream(v.split(",")))
                            .map(String::strip)
                            .collect(Collectors.toSet());
                    var supported = EnumSet.noneOf(Operation.class);
                    if (scopes.contains("chat:write")) {
                        supported.add(Operation.REPLY);
                        supported.add(Operation.EDIT);
                    }
                    if (scopes.contains("reactions:write")) supported.add(Operation.REACT);
                    supported.retainAll(allowed);
                    return (R) new Server(origin, Optional.empty(), principal.account(), scopes, supported);
                }
                if (request == SlackRequests.REPLIES && input instanceof SlackRequests.ChannelThread address) {
                    var response = calls.read(
                            grant,
                            api -> api.conversationsReplies(r -> r.channel(address.channel())
                                    .ts(address.root())
                                    .includeAllMetadata(true)
                                    .limit(100)));
                    if (!response.isOk() || response.getMessages() == null)
                        throw new IllegalStateException("Slack could not confirm the thread");
                    return (R) List.copyOf(response.getMessages());
                }
                throw new IllegalArgumentException("Unknown Slack read");
            } catch (IOException | SlackApiException unavailable) {
                throw new IllegalStateException("Slack read failed");
            }
        }

        @Override
        // The SDK exception can include private message content or a response from the provider.
        @SuppressWarnings({"unchecked", "PMD.PreserveStackTrace"})
        public <Q, R> R change(Change<Q, R> request, Q input) {
            if (!(input instanceof Write write)) throw new IllegalArgumentException("Invalid Slack request");
            boolean start = request == SlackRequests.START;
            if (start != (write.thread() instanceof SlackRequests.Member))
                throw new SecurityException("Invalid Slack destination");
            // Channel review settings govern channel writes. A direct reply checks the original sender,
            // and starting a conversation requires the recipient's grant at the write fence.
            if (write.thread() instanceof SlackRequests.ChannelThread) {
                var operation = request == SlackRequests.POST || request == SlackRequests.DELETE
                        ? Operation.REPLY
                        : request == SlackRequests.EDIT ? Operation.EDIT : Operation.REACT;
                if (!allowed.contains(operation)) throw new SecurityException("Slack action disabled");
            } else if (!start
                    && request != SlackRequests.POST
                    && request != SlackRequests.EDIT
                    && request != SlackRequests.DELETE) {
                throw new SecurityException("Invalid Slack direct reply");
            }
            try {
                return (R) send(request, write);
            } catch (IOException | SlackApiException unavailable) {
                throw new IllegalStateException("Slack did not confirm the write");
            }
        }

        private Result send(Change<?, ?> operation, Write write) throws SlackApiException, IOException {
            String channel = write.thread().channel();
            String ts = write.stamp();
            boolean post = operation == SlackRequests.POST || operation == SlackRequests.START;
            if (!post && !ts.matches("[0-9]{10}[.][0-9]{6}"))
                throw new IllegalArgumentException("Missing Slack message");
            return calls.sendAdmitted(
                    grant,
                    () -> {
                        write.permit().admit(operation);
                        return true;
                    },
                    api -> {
                        if (post) {
                            var response = api.chatPostMessage(r -> r.channel(channel)
                                    .threadTs(write.thread().root())
                                    .replyBroadcast(write.thread() instanceof SlackRequests.ChannelThread thread
                                            && thread.broadcast())
                                    .text(write.value())
                                    .blocks(write.blocks())
                                    .metadata(new Message.Metadata(
                                            "hephaestus_reply", Map.of("delivery", write.marker())))
                                    .unfurlLinks(false)
                                    .unfurlMedia(false));
                            var destination = Objects.requireNonNullElse(response.getChannel(), "");
                            var stamp = Objects.requireNonNullElse(response.getTs(), "");
                            boolean expected = operation == SlackRequests.START
                                    ? destination.matches("D[A-Z0-9]{1,31}")
                                    : channel.equals(destination);
                            if (response.isOk() && (!expected || !stamp.matches("[0-9]{10}[.][0-9]{6}")))
                                throw new IOException("Incomplete Slack receipt");
                            return new Result(response.isOk(), stamp, destination);
                        }
                        if (operation == SlackRequests.EDIT) {
                            var response = api.chatUpdate(r -> r.channel(channel)
                                    .ts(ts)
                                    .text(write.value())
                                    .blocks(write.blocks()));
                            return new Result(response.isOk(), ts, channel);
                        }
                        if (operation == SlackRequests.DELETE) {
                            var response =
                                    api.chatDelete(r -> r.channel(channel).ts(ts));
                            return new Result(
                                    response.isOk() || "message_not_found".equals(response.getError()), ts, channel);
                        }
                        if (operation == SlackRequests.REACT) {
                            var response = api.reactionsAdd(
                                    r -> r.channel(channel).timestamp(ts).name(write.value()));
                            return new Result(response.isOk(), ts, channel);
                        }
                        if (operation == SlackRequests.UNREACT) {
                            var response = api.reactionsRemove(
                                    r -> r.channel(channel).timestamp(ts).name(write.value()));
                            return new Result(
                                    response.isOk() || "no_reaction".equals(response.getError()), ts, channel);
                        }
                        throw new IllegalArgumentException("Unknown Slack write");
                    });
        }
    }
}
