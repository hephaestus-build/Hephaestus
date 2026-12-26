package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PracticeAnswersArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldReturnOnlyPlainValuesAtEveryDepth() {
        var seen = new HashSet<Type>();
        for (var method : Practices.class.getDeclaredMethods()) {
            if (Modifier.isPublic(method.getModifiers())) check(method.getGenericReturnType(), seen);
        }
        assertThat(seen).contains(VersionFacts.class);
    }

    private static void check(Type type, Set<Type> seen) {
        if (!seen.add(type)) return;
        if (type instanceof ParameterizedType generic) {
            assertThat(generic.getRawType()).isIn(Map.class, Set.class, Optional.class, List.class);
            for (Type argument : generic.getActualTypeArguments()) check(argument, seen);
            return;
        }
        if (!(type instanceof Class<?> value)) throw new AssertionError(type);
        if (value.isPrimitive()
                || value.isEnum()
                || value == Long.class
                || value == String.class
                || value == Instant.class) return;
        assertThat(value.isRecord())
                .as("Expected a plain record, got %s", value)
                .isTrue();
        for (var component : value.getRecordComponents()) check(component.getGenericType(), seen);
    }
}
