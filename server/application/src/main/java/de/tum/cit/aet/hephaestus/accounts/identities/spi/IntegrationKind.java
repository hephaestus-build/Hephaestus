package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * The stable name of a tool. Credentials authenticate the exact upper-case name. Delivery keys use its lower-case path.
 * A stored key identifies history even after an adapter is removed. Only a declaration can supply a family or a name
 * for display.
 */
public final class IntegrationKind implements Comparable<IntegrationKind>, ProviderReference.Tool {
    public static final IntegrationKind GITHUB =
            new IntegrationKind(IdentityProviderType.GITHUB, IntegrationFamily.SCM);
    public static final IntegrationKind GITLAB =
            new IntegrationKind(IdentityProviderType.GITLAB, IntegrationFamily.SCM);
    public static final IntegrationKind SLACK =
            new IntegrationKind(IdentityProviderType.SLACK, IntegrationFamily.MESSAGING);
    public static final IntegrationKind OUTLINE =
            new IntegrationKind(IdentityProviderType.OUTLINE, IntegrationFamily.DOCUMENTATION);
    public static final IntegrationKind FIGMA =
            new IntegrationKind(IdentityProviderType.FIGMA, IntegrationFamily.SUBMISSION);

    // The delivery key stores its provider in a varchar(16). A key must fit there without truncation.
    private static final int MAX_NAME_LENGTH = 16;

    private final String name;
    private final @Nullable IntegrationFamily family;
    private final @Nullable IdentityProviderType providerType;
    private final String displayName;

    private IntegrationKind(IdentityProviderType type, IntegrationFamily family) {
        this(type.name(), family, type.displayName(), type);
    }

    /**
     * A tool without an {@link IdentityProviderType} can connect. It can store no work, because work names its server and
     * a server has such a type. It can receive no event, because {@code provider_event} takes only the tools that its
     * check constraint names.
     */
    public IntegrationKind(String name, IntegrationFamily family, String displayName) {
        this(name, family, displayName, null);
        if (Arrays.stream(IdentityProviderType.values())
                .anyMatch(type -> type.name().equals(name)))
            throw new IllegalArgumentException("Reserved identity key");
    }

    private IntegrationKind(
            String name,
            @Nullable IntegrationFamily family,
            String displayName,
            @Nullable IdentityProviderType providerType) {
        if (name.length() > MAX_NAME_LENGTH || !name.matches("[A-Z][A-Z0-9_]*") || displayName.isBlank())
            throw new IllegalArgumentException("Invalid integration key or display name");
        this.name = name;
        this.family = family;
        this.displayName = displayName;
        this.providerType = providerType;
    }

    /** Only the account links are fixed. The connection catalog and Work manifests declare which tools are installed. */
    public static Stream<IntegrationKind> linked() {
        return Arrays.stream(IdentityProviderType.values()).flatMap(type -> Stream.ofNullable(of(type)));
    }

    public static @Nullable IntegrationKind of(IdentityProviderType type) {
        return switch (type) {
            case GITHUB -> GITHUB;
            case GITLAB -> GITLAB;
            case SLACK -> SLACK;
            case OUTLINE -> OUTLINE;
            case FIGMA -> FIGMA;
            case OIDC -> null;
        };
    }

    /**
     * A key read from a row or a message does not establish that the tool is installed. It keeps a name to show: its own,
     * as a word.
     */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static IntegrationKind fromName(String name) {
        return linked().filter(kind -> kind.name.equals(name))
                .findFirst()
                .orElseGet(() -> new IntegrationKind(name, null, word(name), null));
    }

    private static String word(String name) {
        return name.isEmpty()
                ? name
                : name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    public IdentityProviderType scmProviderType() {
        if (family != IntegrationFamily.SCM || providerType == null) {
            throw new IllegalArgumentException("IntegrationKind " + this + " has no SCM identity provider");
        }
        return providerType;
    }

    @JsonValue
    @Override
    public String name() {
        return name;
    }

    public String path() {
        return name.toLowerCase(Locale.ROOT);
    }

    public void requireDeclared() {
        if (family == null) throw new IllegalStateException("No adapter declaration for " + name);
    }

    public IntegrationFamily family() {
        requireDeclared();
        return Objects.requireNonNull(family);
    }

    /** Matching names route to one adapter, so its declarations must agree on their meaning. */
    public void requireSameDeclaration(IntegrationKind other) {
        if (!equals(other) || family() != other.family() || !displayName.equals(other.displayName))
            throw new IllegalStateException("Conflicting integration declarations for " + name);
    }

    public @Nullable IdentityProviderType providerType() {
        return providerType;
    }

    @Override
    public String displayName() {
        return displayName;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof IntegrationKind kind && name.equals(kind.name);
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return name;
    }

    @Override
    public int compareTo(IntegrationKind other) {
        // Preserve the order of the account providers in the catalog and in the API examples.
        if (providerType != null && other.providerType != null) return providerType.compareTo(other.providerType);
        if (providerType != null) return -1;
        if (other.providerType != null) return 1;
        return name.compareTo(other.name);
    }
}
