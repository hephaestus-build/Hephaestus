package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Older workers use the lower-case provider in the delivery key. The database check limits its values. */
@Converter
public class ProviderEventKindConverter implements AttributeConverter<IntegrationKind, String> {
    @Override
    public @Nullable String convertToDatabaseColumn(@Nullable IntegrationKind kind) {
        return kind == null ? null : kind.path();
    }

    @Override
    public @Nullable IntegrationKind convertToEntityAttribute(@Nullable String value) {
        return value == null ? null : read(value);
    }

    /** Native query projections bypass JPA attribute conversion. */
    static IntegrationKind read(String value) {
        return IntegrationKind.fromName(value.toUpperCase(Locale.ROOT));
    }
}
