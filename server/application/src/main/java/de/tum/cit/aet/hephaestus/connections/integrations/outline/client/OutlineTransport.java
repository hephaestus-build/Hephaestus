package de.tum.cit.aet.hephaestus.connections.integrations.outline.client;

import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.AUTH;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.COMMENT;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.COMMENTS;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.CREATE;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.DELETE;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.DOCUMENT;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.IMAGE;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.REACT;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.RESOLVE;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.UNREACT;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.UNRESOLVE;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.UPDATE;
import static de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.USERS;

import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.Attachment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.Create;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.Delete;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.Reaction;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests.Update;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.OutlineApiException;
import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineTransport implements ProviderTransport {
    private final OutlineKeys keys;
    private final OutlineApiClient client;

    @Override
    public String provider() {
        return "outline";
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
        if (team.isBlank()
                || !(credential.orElseThrow() instanceof CredentialBundle.BearerToken bearer)
                || bearer.token().isBlank()
                || (bearer.expiresAt() != null && !bearer.expiresAt().isAfter(Instant.now())))
            throw new SecurityException("Outline requires a current token and team");
        String url = origin.toString();
        String key = bearer.token();
        var source = new Connection(receiver.workspaceId(), receiver.connectionId(), provider(), team);
        var access = new Access(new Connection.Grant(source, version.lifecycle(), version.credential()), team, url);
        var identity = OutlineKeys.Attempt.call(keys, access, () -> client.validateToken(url, key));
        String owner = identity.activeOwner().orElseThrow(SecurityException::new);
        if (!team.equals(identity.teamId()))
            throw new SecurityException("Outline did not confirm the team and account");
        var principal = new Principal(receiver.workspaceId(), receiver.connectionId(), server, provider(), team, owner);
        return new Transport() {
            @Override
            public Principal principal() {
                return principal;
            }

            @Override
            @SuppressWarnings("unchecked")
            public <Q, R> R read(Read<Q, R> operation, Q request) {
                return (R) OutlineKeys.Attempt.call(keys, access, () -> {
                    if (operation == AUTH && receiver.equals(request))
                        return new Server(origin, Optional.empty(), owner, Set.of("auth.info"), allowed);
                    if (operation == IMAGE && request instanceof Attachment file) {
                        if (!version.equals(file.version()))
                            throw new SecurityException("The Outline connection changed");
                        return client.image(url, key, file.id());
                    }
                    if (!(request instanceof UUID id)) throw new IllegalArgumentException("Expected an Outline ID");
                    if (operation == DOCUMENT)
                        return client.findReadableDocument(url, key, id.toString())
                                .map(GrantedOutlineContent::document)
                                .filter(d -> id.toString().equals(d.id()));
                    if (operation == COMMENT)
                        return client.comment(url, key, id)
                                .map(row -> new Comment(
                                        required(row.getId()),
                                        required(row.getDocumentId()),
                                        row.getParentCommentId(),
                                        required(row.getCreatedById()),
                                        GrantedOutlineContent.textOf(row.getData()),
                                        row.getAnchorText(),
                                        row.getResolvedAt() != null,
                                        mentions(row.getData(), owner),
                                        reactions(row.getReactions())));
                    if (operation == COMMENTS)
                        return GrantedOutlineContent.comments(
                                id.toString(),
                                OutlineActivity.comments(client, url, key, id.toString(), LimitWaits.DELIVERY));
                    if (operation == USERS)
                        return OutlineMemberships.documentUsers(
                                client, url, key, id.toString(), null, LimitWaits.DELIVERY);
                    throw new IllegalArgumentException("Unknown Outline read");
                });
            }

            @Override
            @SuppressWarnings("unchecked")
            public <Q, R> R change(Change<Q, R> operation, Q request) {
                var body = new HashMap<String, Object>();
                Operation action;
                if (operation == CREATE && request instanceof Create create) {
                    action = create.parentCommentId().isPresent() ? Operation.REPLY : Operation.COMMENT;
                    body.put("id", create.id().toString());
                    body.put("documentId", create.documentId().toString());
                    create.parentCommentId().ifPresent(parent -> body.put("parentCommentId", parent.toString()));
                    create.anchor().ifPresent(anchor -> {
                        body.put("anchorText", anchor.anchorText());
                        body.put("anchorPrefix", anchor.anchorPrefix());
                        body.put("anchorSuffix", anchor.anchorSuffix());
                    });
                    body.put("data", document(create.paragraphs()));
                } else if (operation == UPDATE && request instanceof Update update) {
                    action = Operation.EDIT;
                    body.put("id", update.id().toString());
                    body.put("data", document(update.paragraphs()));
                } else if ((operation == REACT || operation == UNREACT) && request instanceof Reaction reaction) {
                    action = Operation.REACT;
                    body.put("id", reaction.id().toString());
                    body.put("emoji", reaction.emoji());
                } else if ((operation == RESOLVE || operation == UNRESOLVE) && request instanceof UUID id) {
                    action = operation == RESOLVE ? Operation.RESOLVE : Operation.REOPEN;
                    body.put("id", id.toString());
                } else if (operation == DELETE && request instanceof Delete deletion) {
                    action = deletion.reply() ? Operation.REPLY : Operation.COMMENT;
                    body.put("id", deletion.id().toString());
                } else throw new IllegalArgumentException("Unknown Outline change");
                if (!allowed.contains(action)) throw new SecurityException("Outline action disabled");
                return (R) OutlineKeys.Attempt.call(keys, access, () -> {
                    try {
                        client.write(url, key, "/api/" + operation.operation(), body);
                    } catch (OutlineApiException failure) {
                        if (OutlineRefusals.isForbidden(failure) || OutlineRefusals.isNotFound(failure))
                            return Boolean.FALSE;
                        throw failure;
                    }
                    return Boolean.TRUE;
                });
            }
        };
    }

    /** A label or pasted mention URL cannot address a question to this account. */
    private static boolean mentions(@Nullable Object value, String account) {
        if (!(value instanceof Map<?, ?> node)) return false;
        if ("mention".equals(node.get("type")))
            return node.get("attrs") instanceof Map<?, ?> attrs
                    && "user".equals(attrs.get("type"))
                    && account.equals(attrs.get("modelId"));
        return node.get("content") instanceof List<?> children
                && children.stream().anyMatch(child -> mentions(child, account));
    }

    /** Text nodes only, so that nothing in the text becomes a link, an image or a mention. */
    private static Map<String, Object> document(List<String> paragraphs) {
        return Map.of(
                "type",
                "doc",
                "content",
                paragraphs.stream()
                        .map(text ->
                                Map.of("type", "paragraph", "content", List.of(Map.of("type", "text", "text", text))))
                        .toList());
    }

    private static Map<String, Set<String>> reactions(@Nullable List<Object> rows) {
        var result = new HashMap<String, Set<String>>();
        if (rows == null) return result;
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> reaction)
                    || !(reaction.get("emoji") instanceof String emoji)
                    || !(reaction.get("userIds") instanceof List<?> users)) throw incomplete();
            var ids = result.computeIfAbsent(emoji, _ -> new HashSet<>());
            for (Object user : users) if (user instanceof String id) ids.add(id);
        }
        return result;
    }

    private static String required(@Nullable String value) {
        if (value == null || value.isBlank()) throw incomplete();
        return value;
    }

    private static OutlineApiException incomplete() {
        return new OutlineApiException("Outline returned an incomplete comment");
    }
}
