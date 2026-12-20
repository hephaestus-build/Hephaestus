package de.tum.cit.aet.hephaestus.platform.openapi;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JavaType;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.models.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

// swagger-core inspects declaration annotations; JSpecify nullness is a type-use annotation.
// Only explicit @NonNull marks a property required; primitives use @Schema(requiredMode = REQUIRED).
// JsonInclude.ALWAYS records require every key, including nullable values, except a component whose @Schema says
// NOT_REQUIRED: a request can leave that key out. A @Nullable component that Jackson requires when it reads the
// record (@JsonProperty(required = true)) is required and nullable too: the server refuses a request without it. In
// any other record a @Nullable component is never required, whatever its @Schema says.
@Component
public class JSpecifyRequiredModelConverter implements ModelConverter {

    private static final String BASE_PACKAGE = "de.tum.cit.aet.hephaestus";

    @Override
    public @Nullable Schema<?> resolve(
            AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
        Schema<?> resolved = chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
        if (resolved == null) {
            return null;
        }
        Class<?> raw = rawClass(type.getType());
        if (raw == null || !raw.getName().startsWith(BASE_PACKAGE)) {
            return resolved;
        }
        // The resolved schema is either the object model (properties present) or a $ref to a model
        // swagger-core just defined; in the latter case resolve the referenced model and edit that.
        Schema<?> model = resolved.getProperties() != null ? resolved : referencedModel(resolved, context);
        if (model == null || model.getProperties() == null) {
            return resolved;
        }
        if (raw.isRecord()) {
            JsonInclude inclusion = raw.getAnnotation(JsonInclude.class);
            boolean alwaysPresent = inclusion != null && inclusion.value() == JsonInclude.Include.ALWAYS;
            for (RecordComponent rc : raw.getRecordComponents()) {
                boolean optionalKey = alwaysPresent && declaredNotRequired(rc);
                boolean nullable = rc.getAnnotatedType().isAnnotationPresent(Nullable.class);
                boolean nullKey = nullable && requiredOnRead(rc);
                if ((alwaysPresent && !optionalKey) || nullKey || isNonNull(rc.getAnnotatedType())) {
                    markRequired(model, rc.getName());
                }
                if ((alwaysPresent || nullKey) && nullable) {
                    markNullable(model, rc.getName());
                } else if (nullable && !validatedPresent(rc) && model.getRequired() != null) {
                    // Jackson leaves a null out (non_null), so the key can be absent.
                    model.getRequired().remove(rc.getName());
                }
            }
        } else {
            for (Class<?> c = raw; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && isNonNull(f.getAnnotatedType())) {
                        markRequired(model, f.getName());
                    }
                }
            }
        }
        return resolved;
    }

    /** Whether the component's own {@code @Schema} says that its key can be left out. */
    private static boolean declaredNotRequired(RecordComponent component) {
        return Stream.of(
                        component.getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class),
                        component.getAccessor().getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class))
                .anyMatch(schema -> schema != null && schema.requiredMode() == RequiredMode.NOT_REQUIRED);
    }

    /** Whether Jackson refuses to read the record when the component's key is missing. */
    private static boolean requiredOnRead(RecordComponent component) {
        return Stream.of(
                        component.getAnnotation(JsonProperty.class),
                        component.getAccessor().getAnnotation(JsonProperty.class))
                .anyMatch(property -> property != null && property.required());
    }

    /** Whether request validation refuses the component when it is missing, whatever its nullness. */
    private static boolean validatedPresent(RecordComponent component) {
        return Stream.of(NotNull.class, NotBlank.class, NotEmpty.class)
                .anyMatch(constraint -> component.isAnnotationPresent(constraint)
                        || component.getAccessor().isAnnotationPresent(constraint));
    }

    /** Whether a JSpecify {@code @NonNull} sits at the top level of a type-use position. */
    private static boolean isNonNull(AnnotatedElement annotatedType) {
        return annotatedType.isAnnotationPresent(NonNull.class);
    }

    /** Adds an existing, not-yet-required property to the model's {@code required} list. */
    private static void markRequired(Schema<?> model, String property) {
        if (model.getProperties().containsKey(property)
                && (model.getRequired() == null || !model.getRequired().contains(property))) {
            model.addRequiredItem(property);
        }
    }

    // ALWAYS records require nullable keys too; OpenAPI 3.1 represents null in the value type.
    private static void markNullable(Schema<?> model, String name) {
        Schema<?> property = model.getProperties().get(name);
        if (property == null) return;
        if (property.get$ref() != null
                || property.getOneOf() != null
                || property.getAnyOf() != null
                || property.getAllOf() != null) {
            if (property.getAnyOf() != null
                    && property.getAnyOf().stream().anyMatch(branch -> {
                        Schema<?> value = branch;
                        return value.get$ref() == null
                                && value.getTypes() != null
                                && value.getTypes().contains("null");
                    })) return;
            if (property.getTypes() != null) {
                var nonNullTypes = new HashSet<>(property.getTypes());
                nonNullTypes.remove("null");
                property.setTypes(nonNullTypes.isEmpty() ? null : nonNullTypes);
            }
            if ("null".equals(property.getType())) property.setType(null);
            Schema<Object> nullable = new Schema<>();
            nullable.setDescription(property.getDescription());
            nullable.addAnyOfItem(property);
            Schema<Object> nullValue = new Schema<>();
            nullValue.setTypes(Set.of("null"));
            nullable.addAnyOfItem(nullValue);
            model.addProperty(name, nullable);
            return;
        }
        var types = new HashSet<String>();
        if (property.getTypes() != null) types.addAll(property.getTypes());
        if (property.getType() != null) types.add(property.getType());
        types.add("null");
        property.setType(null);
        property.setTypes(types);
        allowNullEnumValue(property);
    }

    private static <T> void allowNullEnumValue(Schema<T> property) {
        if (property.getEnum() != null && !property.getEnum().contains(null)) {
            property.setEnum(new ArrayList<>(property.getEnum()));
            property.addEnumItemObject(null);
        }
    }

    private static @Nullable Schema<?> referencedModel(Schema<?> resolved, ModelConverterContext context) {
        if (resolved.get$ref() == null || context.getDefinedModels() == null) {
            return null;
        }
        String ref = resolved.get$ref();
        return context.getDefinedModels().get(ref.substring(ref.lastIndexOf('/') + 1));
    }

    /** The class behind a type that swagger-core passes, which can be a Jackson 2 {@code JavaType}. */
    static @Nullable Class<?> rawClass(Type type) {
        if (type instanceof Class<?> c) {
            return c;
        }
        if (type instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> c) {
            return c;
        }
        // swagger-core hands nested property types through as a Jackson JavaType, not a Class.
        if (type instanceof JavaType jt) {
            return jt.getRawClass();
        }
        return null;
    }
}
