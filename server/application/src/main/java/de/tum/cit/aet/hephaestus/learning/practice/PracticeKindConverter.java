package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.jspecify.annotations.Nullable;

@Converter(autoApply = true)
public class PracticeKindConverter implements AttributeConverter<PracticeKind, String> {
    @Override
    public @Nullable String convertToDatabaseColumn(@Nullable PracticeKind kind) {
        return kind == null ? null : kind.value();
    }

    @Override
    public @Nullable PracticeKind convertToEntityAttribute(@Nullable String value) {
        return value == null ? null : new PracticeKind(value);
    }
}
