package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A reference is local to a workspace. A visible object is identified by its source, kind and opaque id. */
@Schema(
        name = "ProviderReference",
        oneOf = {ProviderReference.Visible.class, ProviderReference.Unavailable.class},
        discriminatorProperty = "availability",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "AVAILABLE", schema = ProviderReference.Visible.class),
            @DiscriminatorMapping(value = "REMOVED", schema = ProviderReference.Visible.class),
            @DiscriminatorMapping(value = "UNAVAILABLE", schema = ProviderReference.Unavailable.class)
        })
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "availability",
        visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(
            value = ProviderReference.Visible.class,
            names = {"AVAILABLE", "REMOVED"}),
    @JsonSubTypes.Type(value = ProviderReference.Unavailable.class, name = "UNAVAILABLE")
})
public sealed interface ProviderReference {
    Unavailable UNAVAILABLE = new Unavailable("UNAVAILABLE");

    @Schema(
            name = "ProviderPlace",
            oneOf = {VisiblePlace.class, Unavailable.class},
            discriminatorProperty = "availability",
            discriminatorMapping = {
                @DiscriminatorMapping(value = "AVAILABLE", schema = VisiblePlace.class),
                @DiscriminatorMapping(value = "REMOVED", schema = VisiblePlace.class),
                @DiscriminatorMapping(value = "UNAVAILABLE", schema = Unavailable.class)
            })
    @JsonTypeInfo(
            use = JsonTypeInfo.Id.NAME,
            include = JsonTypeInfo.As.EXISTING_PROPERTY,
            property = "availability",
            visible = true)
    @JsonSubTypes({
        @JsonSubTypes.Type(
                value = VisiblePlace.class,
                names = {"AVAILABLE", "REMOVED"}),
        @JsonSubTypes.Type(value = ProviderReference.Unavailable.class, name = "UNAVAILABLE")
    })
    sealed interface Place {}

    @Schema(name = "UnavailableReference")
    record Unavailable(
            @NonNull @Schema(allowableValues = "UNAVAILABLE")
            String availability) implements ProviderReference, Place {
        public Unavailable {
            if (!"UNAVAILABLE".equals(availability)) throw new IllegalArgumentException("Invalid availability");
        }
    }

    interface Tool {
        String name();

        String displayName();
    }

    @Schema(name = "ProviderOrigin")
    record Origin(
            @NonNull String sourceKey,
            @NonNull String provider,
            @NonNull String name,
            @Nullable String host) {
        public static Origin connection(long id, Tool kind, @Nullable String server) {
            return of(Long.toString(id), kind, server);
        }

        public static Origin submission(Tool kind) {
            return of("submission:" + kind.name(), kind, null);
        }

        public static Origin of(String key, Tool kind, @Nullable String server) {
            var host = ScmOrigin.serverUrl(server)
                    .map(url -> URI.create(url).getRawAuthority())
                    .orElse(null);
            return new Origin(key, kind.name(), kind.displayName(), host);
        }

        /** A published link names one import without exposing its database key or account path. */
        public Origin published(SystemSecrets secrets) {
            var key = secrets.mac("public-activity-source", provider + ":" + host + ":" + sourceKey);
            return new Origin("public:" + key, provider, name, host);
        }

        /** Members can resolve a public link to their private source key without a second request. */
        public Visible activityTool(@Nullable String title, SystemSecrets secrets) {
            return tool(published(secrets).sourceKey(), title, false, null, null);
        }

        public Visible tool(@Nullable String title, boolean disconnected) {
            return tool(title, disconnected, null, null);
        }

        public Visible tool(
                @Nullable String title, boolean disconnected, @Nullable Place place, @Nullable String managementUrl) {
            return tool(sourceKey, title, disconnected, place, managementUrl);
        }

        private Visible tool(
                String id,
                @Nullable String title,
                boolean disconnected,
                @Nullable Place place,
                @Nullable String managementUrl) {
            return new Visible(
                    disconnected ? "REMOVED" : "AVAILABLE",
                    id,
                    "tool",
                    this,
                    new Noun("tool", "tools"),
                    null,
                    title == null || title.isBlank() ? name : title,
                    null,
                    managementUrl,
                    null,
                    null,
                    disconnected ? List.of(new Fact("DISCONNECTED", "Disconnected")) : null,
                    place);
        }

        public Visible channel(String id, @Nullable String title) {
            return channel(id, title, null);
        }

        public Visible channel(String id, @Nullable String title, @Nullable String url) {
            return new Visible(
                    "AVAILABLE",
                    id,
                    "chat.channel",
                    this,
                    new Noun("channel", "channels"),
                    null,
                    title,
                    null,
                    url,
                    null,
                    null,
                    null,
                    null);
        }

        public Visible collection(String id, @Nullable String title, boolean deleted) {
            return new Visible(
                    deleted ? "REMOVED" : "AVAILABLE",
                    id,
                    "docs.collection",
                    this,
                    new Noun("collection", "collections"),
                    null,
                    title,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }

        public Visible designFile(String id, String title) {
            return design(id, "design.file", new Noun("file", "files"), title);
        }

        public Visible designFolder(String id, String title) {
            return design(id, "design.folder", new Noun("folder", "folders"), title);
        }

        private Visible design(String id, String kind, Noun noun, String title) {
            return new Visible("AVAILABLE", id, kind, this, noun, null, title, null, null, null, null, null, null);
        }

        public Visible person(String id, @Nullable String login, @Nullable String title, @Nullable String avatarUrl) {
            return person(id, login, title, avatarUrl, null);
        }

        public Visible person(
                String id,
                @Nullable String login,
                @Nullable String title,
                @Nullable String avatarUrl,
                @Nullable String url) {
            return new Visible(
                    "AVAILABLE",
                    id,
                    "person",
                    this,
                    new Noun("person", "people"),
                    login,
                    title,
                    null,
                    url,
                    avatarUrl,
                    null,
                    null,
                    null);
        }
    }

    @Schema(name = "ProviderNoun")
    record Noun(@NonNull String one, @NonNull String many) {}

    @Schema(name = "ProviderFact")
    record Fact(@NonNull String code, @NonNull String name) {}

    @Schema(name = "ProviderState")
    record State(
            @NonNull String code,
            @NonNull String name,
            @Nullable Instant observedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "VisibleReference")
    record Visible(
            @NonNull @Schema(allowableValues = {"AVAILABLE", "REMOVED"})
            String availability,

            @NonNull String id,
            @NonNull String kind,
            @NonNull Origin origin,
            @NonNull Noun noun,
            @Nullable String nativeLabel,
            @Nullable String title,
            @Nullable String path,
            @Nullable String url,
            @Nullable String avatarUrl,
            @Nullable State state,
            @Nullable List<Fact> traits,
            @Nullable Place place,
            @Nullable String itemId)
            implements ProviderReference {
        public Visible(
                String availability,
                String id,
                String kind,
                Origin origin,
                Noun noun,
                @Nullable String nativeLabel,
                @Nullable String title,
                @Nullable String path,
                @Nullable String url,
                @Nullable String avatarUrl,
                @Nullable State state,
                @Nullable List<Fact> traits,
                @Nullable Place place) {
            this(
                    availability,
                    id,
                    kind,
                    origin,
                    noun,
                    nativeLabel,
                    title,
                    path,
                    url,
                    avatarUrl,
                    state,
                    traits,
                    place,
                    null);
        }

        public Visible withState(State current) {
            return new Visible(
                    availability,
                    id,
                    kind,
                    origin,
                    noun,
                    nativeLabel,
                    title,
                    path,
                    url,
                    avatarUrl,
                    current,
                    traits,
                    place,
                    itemId);
        }

        /** Call only after Work admits this exact item for the reader of a member response. */
        public Visible withItemId(String admittedId) {
            return new Visible(
                    availability,
                    id,
                    kind,
                    origin,
                    noun,
                    nativeLabel,
                    title,
                    path,
                    url,
                    avatarUrl,
                    state,
                    traits,
                    place,
                    admittedId);
        }

        public Visible {
            if (removed(availability)) {
                url = null;
                avatarUrl = null;
                itemId = null;
            }
            if (traits != null) traits = List.copyOf(traits);
        }

        public VisiblePlace asPlace() {
            return new VisiblePlace(
                    availability, id, kind, origin, noun, nativeLabel, title, path, url, avatarUrl, state, traits);
        }
    }

    /** A place cannot have a place of its own. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "VisibleProviderPlace")
    record VisiblePlace(
            @NonNull @Schema(allowableValues = {"AVAILABLE", "REMOVED"})
            String availability,

            @NonNull String id,
            @NonNull String kind,
            @NonNull Origin origin,
            @NonNull Noun noun,
            @Nullable String nativeLabel,
            @Nullable String title,
            @Nullable String path,
            @Nullable String url,
            @Nullable String avatarUrl,
            @Nullable State state,
            @Nullable List<Fact> traits)
            implements Place {
        public VisiblePlace {
            if (removed(availability)) {
                url = null;
                avatarUrl = null;
            }
            if (traits != null) traits = List.copyOf(traits);
        }
    }

    private static boolean removed(String availability) {
        return switch (availability) {
            case "AVAILABLE" -> false;
            case "REMOVED" -> true;
            default -> throw new IllegalArgumentException("Invalid availability");
        };
    }
}
