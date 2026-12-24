package de.tum.cit.aet.hephaestus.agentruns.gateway;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Marks a field of the sandbox routes required when its record does not declare it {@link Nullable}. The shared model
 * converter marks only what an annotation states, so a field that became optional would change nothing in the file. Two
 * records with one schema name stop the generation, because springdoc would publish one of them for both.
 */
@SuppressWarnings("rawtypes")
final class DeclaredFields {

    private static final String APPLICATION = "de.tum.cit.aet.hephaestus.";

    private final Map<String, Schema> schemas;
    private final Map<String, Class<?>> types = new HashMap<>();
    private final Set<Visit> visited = new HashSet<>();

    private record Visit(Class<?> type, boolean answer) {}

    DeclaredFields(Map<String, Schema> schemas) {
        this.schemas = schemas;
    }

    void require(List<Class<?>> controllers) {
        for (Class<?> controller : controllers) {
            Set<Method> handlers = MethodIntrospector.selectMethods(controller, (ReflectionUtils.MethodFilter)
                    method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class));
            for (Method handler : handlers) {
                visit(ResolvableType.forMethodReturnType(handler), true);
                for (int index = 0; index < handler.getParameterCount(); index++) {
                    if (handler.getParameters()[index].isAnnotationPresent(RequestBody.class))
                        visit(ResolvableType.forMethodParameter(handler, index), false);
                }
            }
        }
    }

    private void visit(ResolvableType type, boolean answer) {
        for (ResolvableType argument : type.getGenerics()) visit(argument, answer);
        Class<?> raw = type.resolve();
        if (raw == null || !raw.getName().startsWith(APPLICATION) || !visited.add(new Visit(raw, answer))) return;
        if (raw.isSealed())
            Arrays.stream(raw.getPermittedSubclasses()).forEach(each -> visit(ResolvableType.forClass(each), answer));
        if (!raw.isRecord() || writtenAsOneValue(raw)) return;
        Schema<?> schema = schema(raw);
        var required = new TreeSet<String>(schema.getRequired() == null ? List.of() : schema.getRequired());
        for (var component : raw.getRecordComponents()) {
            if (hidden(component)) continue;
            // The server reads a missing primitive of a request as its zero.
            boolean optional = component.getAnnotatedType().isAnnotationPresent(Nullable.class)
                    || (!answer && component.getType().isPrimitive());
            if (!optional && schema.getProperties().containsKey(component.getName())) required.add(component.getName());
            visit(ResolvableType.forMethodReturnType(component.getAccessor()), answer);
        }
        schema.setRequired(required.isEmpty() ? null : List.copyOf(required));
    }

    /**
     * The description leaves out such a field, and with it a type that only this field uses. No check finds a hidden
     * field that a sandbox route sends all the same.
     */
    private static boolean hidden(RecordComponent component) {
        var described = component.getAccessor().getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
        return described != null && described.hidden();
    }

    /** Such a record is a string or a number on the wire, so it has no fields to mark. */
    private static boolean writtenAsOneValue(Class<?> type) {
        return Arrays.stream(type.getMethods()).anyMatch(method -> method.isAnnotationPresent(JsonValue.class));
    }

    private Schema<?> schema(Class<?> type) {
        var named = type.getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
        String name = named == null || named.name().isBlank() ? type.getSimpleName() : named.name();
        Class<?> other = types.putIfAbsent(name, type);
        if (other != null && other != type)
            throw new IllegalStateException("Two records of the sandbox routes have the schema name " + name + ": "
                    + other.getName() + " and " + type.getName() + ". Give one @Schema(name = ...).");
        Schema<?> schema = schemas.get(name);
        if (schema != null && schema.getProperties() != null) return schema;
        // A subtype keeps its own fields in an allOf branch beside the reference to its parent.
        if (schema != null && schema.getAllOf() != null)
            for (Schema<?> branch : schema.getAllOf()) if (branch.getProperties() != null) return branch;
        throw new IllegalStateException("The description has no fields for " + type.getName());
    }
}
