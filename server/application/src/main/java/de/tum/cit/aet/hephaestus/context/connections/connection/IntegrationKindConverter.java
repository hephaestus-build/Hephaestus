package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;

/** The settings stay registered while stored rows can still be read, even when the tool is turned off. */
@Converter(autoApply = true)
public class IntegrationKindConverter implements AttributeConverter<IntegrationKind, String> {
    private final List<IntegrationKind> kinds;

    /** Schema comparison has no Spring beans. */
    public IntegrationKindConverter() {
        this(List.of());
    }

    @Autowired
    IntegrationKindConverter(List<ConnectionSettingsType> settings) {
        kinds = settings.stream().map(ConnectionSettingsType::kind).distinct().toList();
    }

    @Override
    public @Nullable String convertToDatabaseColumn(@Nullable IntegrationKind kind) {
        return kind == null ? null : kind.name();
    }

    @Override
    public @Nullable IntegrationKind convertToEntityAttribute(@Nullable String value) {
        if (value == null) return null;
        return kinds.stream()
                .filter(kind -> kind.name().equals(value))
                .findFirst()
                .orElseGet(() -> IntegrationKind.fromName(value));
    }
}
