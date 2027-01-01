package de.tum.cit.aet.hephaestus.context.connections.integrations;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the adapter of a tool read in a delivery that passed its check. It reads each delivery once: {@link
 * ConnectionLookup} compares the sender with the connections, the inbox stores the rest, and nobody asks the adapter
 * again.
 *
 * @param subject the subject of the event in the inbox
 * @param sender who sent the event, or {@code null} when the delivery names nobody. Then no connection receives it.
 * @param onlyRemoves whether the event only ends our access or removes stored data, and its handler asks the tool
 *     nothing. Then neither a paused workspace nor a refused credential makes it wait in the inbox.
 * @param whilePaused whether a paused workspace admits the event. An event that only removes never adds data, and the
 *     choice of a person counts at any time. GitHub reports a change of an installation once, so the workspace would
 *     miss it after the resume.
 * @param about the resources that the delivery names, as the adapter reads them from the verified payload
 */
public record VerifiedEvent(
        String subject, @Nullable Sender sender, boolean onlyRemoves, boolean whilePaused, List<String> about) {
    public VerifiedEvent {
        about = List.copyOf(about);
    }

    /** An event of the connected tool. A paused workspace admits only the one that only removes. */
    public VerifiedEvent(String subject, @Nullable Sender sender, boolean onlyRemoves, List<String> about) {
        this(subject, sender, onlyRemoves, onlyRemoves, about);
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
    public record Team(
            String serverUrl, String id, @Nullable UUID appId) implements Sender {}

    /**
     * An installation of our app. Its events about work also reach the other connections that read the same work.
     *
     * @param serverUrl the server of the tool, as the identities of the tool name it
     * @param work the work that the event is about, or {@code null} when it is about the installation itself
     */
    public record Installation(
            String serverUrl,
            long appId,
            String id,
            @Nullable Work work) implements Sender {}

    /**
     * @param owner the login of the account that owns the work
     * @param repository the name of the repository without its owner, or {@code null} for an event of the whole account
     */
    public record Work(String owner, @Nullable String repository) {}
}
