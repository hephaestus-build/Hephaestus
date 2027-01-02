package de.tum.cit.aet.hephaestus.context.connections.connection;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.metamodel.spi.ValueAccess;
import org.hibernate.type.SqlTypes;
import org.hibernate.usertype.CompositeUserType;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.NamedType;

/**
 * Stores a {@link ConnectionConfig} as typed columns for the provider's address and IDs, and its other settings as JSON.
 *
 * <p>The stored JSON holds no key that has a column, and it names its record in {@code mode}. An older server looks for
 * {@code type}, so it fails on such a row. Without that difference, it would read a GitHub Enterprise connection as one
 * on github.com.
 *
 * <p>Hibernate asks Spring for this type ({@code hibernate.cdi.extensions}), so it knows the settings of every tool.
 */
class ConnectionConfigType implements CompositeUserType<ConnectionConfig> {

    /**
     * The attributes that a query can name, such as {@code connection.config.settings}. All but {@code settings} have the
     * name of their component in {@link ConnectionConfig}.
     */
    static class Columns {
        @Column(name = "github_app_id")
        @Nullable
        Long appId;

        @Column(name = "gitlab_group_id")
        @Nullable
        Long gitlabGroupId;

        @Column(name = "github_installation_id")
        @Nullable
        Long installationId;

        @Column(name = "app_id")
        @Nullable
        UUID oauthAppId;

        /** Spelled as in {@code integration_server.server_url}, because queries join the two. */
        @Column(name = "server_url", length = 512)
        @Nullable
        @Convert(converter = ServerAddress.Storage.class)
        ServerAddress serverUrl;

        @JdbcTypeCode(SqlTypes.JSON)
        @Column(name = "config", columnDefinition = "jsonb", nullable = false)
        @Nullable
        Map<String, Object> settings;

        @Column(name = "provider_team_id", length = 128)
        @Nullable
        String teamId;
    }

    /** Hibernate numbers the attributes of {@link Columns} in alphabetical order. */
    private static final List<String> ATTRIBUTES =
            List.of("appId", "gitlabGroupId", "installationId", "oauthAppId", "serverUrl", "settings", "teamId");

    private static final int SETTINGS = ATTRIBUTES.indexOf("settings");

    private static final TypeReference<Map<String, Object>> KEYS = new TypeReference<>() {};

    private final JsonMapper mapper;

    /** For a tool that reads only the columns, such as the comparison of the schema. It can read no settings. */
    ConnectionConfigType() {
        this(List.of());
    }

    @Autowired
    ConnectionConfigType(List<ConnectionSettingsType> types) {
        var builder = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
                .enable(DeserializationFeature.USE_LONG_FOR_INTS);
        types.forEach(type -> builder.registerSubtypes(new NamedType(type.settings(), type.storedName())));
        mapper = builder.build();
    }

    @Override
    public @Nullable Object getPropertyValue(ConnectionConfig config, int attribute) {
        if (ATTRIBUTES.get(attribute).equals("oauthAppId")) return config.oauthAppId();
        if (ATTRIBUTES.get(attribute).equals("serverUrl")) return config.server();
        Map<String, Object> keys = mapper.convertValue(config, KEYS);
        if (attribute != SETTINGS) return keys.get(ATTRIBUTES.get(attribute));
        ATTRIBUTES.forEach(keys::remove);
        keys.put("mode", Objects.requireNonNull(keys.remove("type")));
        return keys;
    }

    @Override
    public ConnectionConfig instantiate(ValueAccess values) {
        Map<String, @Nullable Object> keys = new HashMap<>();
        mapper.convertValue(values.getValue(SETTINGS, Map.class), KEYS).forEach(keys::put);
        keys.put("type", keys.remove("mode"));
        for (int attribute = 0; attribute < ATTRIBUTES.size(); attribute++) {
            if (attribute != SETTINGS) keys.put(ATTRIBUTES.get(attribute), values.getValue(attribute, Object.class));
        }
        ConnectionConfig config = mapper.convertValue(keys, ConnectionConfig.class);
        // A config without an address can mean github.com. A row without one is broken, so its token must not go there.
        if (!Objects.equals(config.server(), keys.get("serverUrl")))
            throw new IllegalStateException("A stored connection does not name its server");
        if (!Objects.equals(config.oauthAppId(), keys.get("oauthAppId")))
            throw new IllegalStateException("A stored connection does not name its app");
        return config;
    }

    @Override
    public Class<?> embeddable() {
        return Columns.class;
    }

    @Override
    public Class<ConnectionConfig> returnedClass() {
        return ConnectionConfig.class;
    }

    @Override
    public boolean equals(@Nullable ConnectionConfig first, @Nullable ConnectionConfig second) {
        return Objects.equals(first, second);
    }

    @Override
    public int hashCode(ConnectionConfig config) {
        return config.hashCode();
    }

    @Override
    public ConnectionConfig deepCopy(ConnectionConfig config) {
        return config;
    }

    @Override
    public boolean isMutable() {
        return false;
    }

    @Override
    public Serializable disassemble(ConnectionConfig config) {
        return mapper.writeValueAsString(config);
    }

    @Override
    public ConnectionConfig assemble(Serializable cached, Object owner) {
        return mapper.readValue((String) cached, ConnectionConfig.class);
    }

    @Override
    public ConnectionConfig replace(ConnectionConfig detached, ConnectionConfig managed, Object owner) {
        return detached;
    }
}
