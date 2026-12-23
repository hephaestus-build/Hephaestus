package de.tum.cit.aet.hephaestus.connections.provider;

import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the adapter of a tool read in a delivery that passed its check. It reads each delivery once: {@link
 * ConnectionLookup} compares the sender with the connections, the inbox stores the rest, and nobody asks the adapter
 * again.
 *
 * @param subject the subject of the event in the inbox
 * @param sender who sent the event, or {@code null} when the delivery names nobody. Then no connection receives it.
 * @param endsAccess whether the tool says that it removed our app or revoked our token
 * @param whilePaused whether a paused workspace still handles the event. An event that ends our access erases data and
 *     never adds any, and the choice of a person counts at any time.
 * @param headers what the inbox stores as the headers of the event. Never copy a request header that the check did not
 *     prove: a sender can write it.
 */
public record VerifiedEvent(
        String subject, @Nullable Sender sender, boolean endsAccess, boolean whilePaused, Map<String, String> headers) {
    public VerifiedEvent {
        headers = Map.copyOf(headers);
    }

    /** An event of the connected tool. A paused workspace handles only the one that ends our access. */
    public VerifiedEvent(String subject, @Nullable Sender sender, boolean endsAccess, Map<String, String> headers) {
        this(subject, sender, endsAccess, endsAccess, headers);
    }

    public sealed interface Sender {}

    /**
     * A webhook that Hephaestus registered for one connection, as its credential names it. A replaced webhook still signs
     * its deliveries.
     *
     * @param groupId the group at the tool that the connection follows
     * @param projectId the project of a project webhook, or {@code null} for the webhook of the group
     */
    public record Webhook(
            String serverUrl,
            long workspaceId,
            long connectionId,
            long groupId,
            UUID registration,
            UUID hook,
            @Nullable Long projectId)
            implements Sender {}

    /**
     * A subscription by the ID that the tool gave it. Its delivery names no server.
     *
     * @param route the address that the subscription posts to. Each registration gets a new one.
     */
    public record Subscription(String nativeId, String route) implements Sender {}

    /**
     * A team or an account at the tool, by the ID that its connection has.
     *
     * @param serverUrl the server of the tool, as the identities of the tool name it
     */
    public record Team(String serverUrl, String id) implements Sender {}

    /**
     * An installation of our app. Its events about work also reach the other connections that read the same work.
     *
     * @param serverUrl the server of the tool, as the identities of the tool name it
     * @param work the work that the event is about, or {@code null} when it is about the installation itself
     */
    public record Installation(
            String serverUrl, String id, @Nullable Work work) implements Sender {}

    /**
     * @param owner the login of the account that owns the work
     * @param repository the name of the repository without its owner, or {@code null} for an event of the whole account
     */
    public record Work(String owner, @Nullable String repository) {}
}
