package de.tum.cit.aet.hephaestus.context.integrations.figma.connections;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.WritePermit;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Only the Figma client handles the temporary addresses returned by the images endpoint. */
public final class FigmaApi {
    public static final URI ORIGIN = URI.create("https://www.figma.com");
    public static final Read<String, JsonNode> FILE = new Read<>("figma.file");
    public static final Read<Revision, JsonNode> PAGES = new Read<>("figma.pages");
    public static final Read<Revision, JsonNode> CONTENT = new Read<>("figma.content");
    public static final Read<Node, JsonNode> NODE = new Read<>("figma.node");
    public static final Read<Node, byte[]> IMAGE = new Read<>("figma.image");
    public static final Read<String, JsonNode> COMMENTS = new Read<>("figma.comments");
    public static final Read<Versions, JsonNode> VERSIONS = new Read<>("figma.versions");
    public static final Read<String, JsonNode> FILES = new Read<>("figma.folder.files");
    public static final Read<String, JsonNode> META = new Read<>("figma.metadata");
    public static final Read<SyncRun.FullPageRequest, SyncRun.Page<List<FigmaCatalog.File>>> LIST =
            new Read<>("figma.selection");
    public static final Read<String, SyncRun.Answer<FigmaCatalog.File>> RECHECK = new Read<>("figma.recheck");
    public static final Set<Read<?, ?>> READS =
            Set.of(FILE, PAGES, CONTENT, NODE, IMAGE, COMMENTS, VERSIONS, FILES, META, LIST, RECHECK);

    public static final Change<Comment, JsonNode> COMMENT = new Change<>("figma.comment");
    public static final Change<Comment, JsonNode> REPLY = new Change<>("figma.reply");
    public static final Change<Reaction, Boolean> REACT = new Change<>("figma.react");
    public static final Change<Reaction, Boolean> UNREACT = new Change<>("figma.remove_reaction");
    public static final Change<Message, Boolean> DELETE = new Change<>("figma.delete_comment");

    private FigmaApi() {}

    public static String key(String value) {
        if (!value.matches("[a-zA-Z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid Figma key");
        return value;
    }

    public static boolean isNodeId(String id) {
        return id.matches("[0-9]{1,20}:[0-9]{1,20}");
    }

    public static String nodeId(String id) {
        if (!isNodeId(id)) throw new IllegalArgumentException("Invalid Figma node ID");
        return id;
    }

    public record Versions(String file, Optional<String> before) {
        public Versions {
            key(file);
            if (before.isPresent() && !before.orElseThrow().matches("[0-9]{1,30}"))
                throw new IllegalArgumentException("Invalid Figma version");
        }
    }

    public record Revision(String file, String version) {
        public Revision {
            key(file);
            key(version);
        }
    }

    public record Node(String file, String id, String version) {
        public Node {
            key(file);
            nodeId(id);
            key(version);
        }
    }

    public record Comment(
            String file, Optional<String> frame, Optional<String> parent, String message, WritePermit permit) {
        public Comment {
            key(file);
            frame.ifPresent(FigmaApi::nodeId);
            parent.ifPresent(FigmaApi::key);
            if (frame.isPresent() == parent.isPresent() || message.isBlank())
                throw new IllegalArgumentException("Choose a frame or a thread");
        }
    }

    public record Message(String file, String comment, WritePermit permit) {
        public Message {
            key(file);
            key(comment);
        }
    }

    public record Reaction(Message message, String emoji) {
        public Reaction {
            if (!emoji.matches(":[a-zA-Z0-9_+-]{1,64}:(:skin-tone-[2-6]:)?"))
                throw new IllegalArgumentException("Use a Figma emoji shortcode");
        }
    }

    public enum Reason {
        REFUSED,
        MISSING,
        TOO_LARGE,
        UNAVAILABLE
    }

    public static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final Reason reason;
        private final boolean credential;

        public Failure(Reason reason) {
            this(reason, false);
        }

        private Failure(Reason reason, boolean credential) {
            super(reason.name());
            this.reason = reason;
            this.credential = credential;
        }

        /** Figma refused the token of the connection, or it expired. That says nothing about what was asked for. */
        public static Failure credential() {
            return new Failure(Reason.REFUSED, true);
        }

        public static Failure credential(Failure refused) {
            var failure = credential();
            failure.initCause(refused);
            return failure;
        }

        public boolean ofCredential() {
            return credential;
        }

        public Reason reason() {
            return reason;
        }
    }
}
