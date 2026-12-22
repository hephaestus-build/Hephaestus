package de.tum.cit.aet.hephaestus.workspaces.isolation;

import com.fasterxml.jackson.annotation.JsonValue;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.NotNull;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.BeanUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.HandlerMethod;

/**
 * The inputs of a handler method that can hold an id, read from its signature: path variables, query parameters, the
 * fields of a parameter object, headers, and the components of the request body, nested ones by their dotted path.
 *
 * <p>An enum, a flag, a time and a fraction cannot name a row, so they are left out by their type. A whole number that
 * is no {@code long} is left out too: every id here is a {@code long}, a UUID or a text.
 */
final class RouteInputs {
    enum Place {
        PATH,
        QUERY,
        HEADER,
        BODY
    }

    /** One input: where the request carries it, and its name there. */
    record Input(Place place, String name) {}

    private static final Set<Class<?>> GIVEN_BY_THE_SERVER = Set.of(
            WorkspaceContext.class,
            SandboxRun.class,
            HttpServletRequest.class,
            HttpServletResponse.class,
            Pageable.class,
            WebRequest.class);

    private RouteInputs() {}

    private static boolean isGivenByTheServer(Class<?> type) {
        return GIVEN_BY_THE_SERVER.contains(type) || Principal.class.isAssignableFrom(type);
    }

    static List<Input> of(HandlerMethod handler) {
        List<Input> inputs = new ArrayList<>();
        for (MethodParameter parameter : handler.getMethodParameters()) {
            var path = parameter.getParameterAnnotation(PathVariable.class);
            var query = parameter.getParameterAnnotation(RequestParam.class);
            var header = parameter.getParameterAnnotation(RequestHeader.class);
            if (path != null) {
                add(
                        inputs,
                        Place.PATH,
                        name(path.name(), path.value(), parameter),
                        parameter.getGenericParameterType());
            } else if (query != null) {
                add(
                        inputs,
                        Place.QUERY,
                        name(query.name(), query.value(), parameter),
                        parameter.getGenericParameterType());
            } else if (header != null) {
                add(
                        inputs,
                        Place.HEADER,
                        name(header.name(), header.value(), parameter),
                        parameter.getGenericParameterType());
            } else if (parameter.hasParameterAnnotation(RequestBody.class)) {
                add(inputs, Place.BODY, "", parameter.getGenericParameterType());
            } else if (!isGivenByTheServer(parameter.getParameterType())
                    && !parameter.hasParameterAnnotation(AuthenticationPrincipal.class)) {
                for (Property property : properties(parameter.getParameterType()))
                    add(inputs, Place.QUERY, property.name(), property.type());
            }
        }
        return inputs.stream().distinct().toList();
    }

    /** The names of the inputs without which the handler refuses the request. */
    static Set<String> required(HandlerMethod handler) {
        Set<String> required = new LinkedHashSet<>();
        for (MethodParameter parameter : handler.getMethodParameters()) {
            var query = parameter.getParameterAnnotation(RequestParam.class);
            if (query != null) {
                if (query.required() && query.defaultValue().equals(ValueConstants.DEFAULT_NONE))
                    required.add(name(query.name(), query.value(), parameter));
            } else if (parameter.getParameterType().isRecord()
                    && !isGivenByTheServer(parameter.getParameterType())
                    && !parameter.hasParameterAnnotation(RequestBody.class)) {
                for (RecordComponent component : parameter.getParameterType().getRecordComponents())
                    if (component.getAccessor().isAnnotationPresent(NotNull.class)) required.add(component.getName());
            }
        }
        return required;
    }

    private static String name(String name, String value, MethodParameter parameter) {
        if (!name.isEmpty()) return name;
        return value.isEmpty() ? Objects.requireNonNull(parameter.getParameterName(), parameter::toString) : value;
    }

    private static void add(List<Input> inputs, Place place, String name, Type type) {
        Set<String> leaves = new LinkedHashSet<>();
        leaves(name, type, leaves, List.of());
        leaves.forEach(leaf -> inputs.add(new Input(place, leaf)));
    }

    /** The dotted names below {@code name} whose type can hold an id. */
    private static void leaves(String name, Type type, Set<String> leaves, List<Type> within) {
        if (type instanceof ParameterizedType generic) {
            Class<?> raw = (Class<?>) generic.getRawType();
            // A collection or a wrapper of one value: the elements are what it carries.
            if (Collection.class.isAssignableFrom(raw) || generic.getActualTypeArguments().length == 1) {
                leaves(name, generic.getActualTypeArguments()[0], leaves, within);
                return;
            }
            leaves.add(name);
            return;
        }
        if (type instanceof WildcardType wildcard) {
            leaves(name, wildcard.getUpperBounds()[0], leaves, within);
            return;
        }
        if (!(type instanceof Class<?> value)) {
            leaves.add(name);
            return;
        }
        if (value.isArray() && value != byte[].class) {
            leaves(name, value.getComponentType(), leaves, within);
            return;
        }
        if (cannotNameARow(value) || within.contains(value)) return;
        if (!value.isRecord() || isWrittenAsOneValue(value)) {
            leaves.add(name);
            return;
        }
        List<Type> inside = new ArrayList<>(within);
        inside.add(value);
        for (RecordComponent component : value.getRecordComponents())
            leaves(
                    name.isEmpty() ? component.getName() : name + "." + component.getName(),
                    component.getGenericType(),
                    leaves,
                    inside);
    }

    private static boolean cannotNameARow(Class<?> type) {
        return type.isEnum()
                || type == boolean.class
                || type == Boolean.class
                || type == int.class
                || type == Integer.class
                || type == double.class
                || type == Double.class
                || type == BigDecimal.class
                || type == byte[].class
                || Temporal.class.isAssignableFrom(type);
    }

    /** A record around one text, such as an item kind: JSON holds the text itself. */
    private static boolean isWrittenAsOneValue(Class<?> record) {
        return Arrays.stream(record.getDeclaredMethods())
                        .anyMatch(method -> AnnotatedElementUtils.hasAnnotation(method, JsonValue.class))
                || Arrays.stream(record.getRecordComponents())
                        .anyMatch(component -> component.getAccessor().isAnnotationPresent(JsonValue.class));
    }

    private record Property(String name, Type type) {}

    private static List<Property> properties(Class<?> type) {
        if (type.isRecord())
            return Arrays.stream(type.getRecordComponents())
                    .map(component -> new Property(component.getName(), component.getGenericType()))
                    .toList();
        List<Property> properties = new ArrayList<>();
        for (var property : BeanUtils.getPropertyDescriptors(type)) {
            var setter = property.getWriteMethod();
            if (setter != null) properties.add(new Property(property.getName(), setter.getGenericParameterTypes()[0]));
        }
        if (properties.isEmpty())
            throw new IllegalStateException("The sweep cannot read the inputs of a parameter of type " + type);
        return properties;
    }
}
