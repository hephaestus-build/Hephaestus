package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceOwner;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Which handlers serve staff (instance admins, workspace admins and owners), and what a response of one can hold. */
final class StaffResponses {

    private static final String INSTANCE_ADMIN_GATE = "hasAuthority('app_admin')";
    private static final Pattern WORKSPACE_STAFF_GATE = Pattern.compile("@workspaceSecure\\.(isAdmin|isOwner)\\b");

    private StaffResponses() {}

    /** The types and the fields that a response reaches. */
    record Reach(Set<Class<?>> types, Set<Field> fields) {}

    static Stream<Method> handlers(JavaClasses classes) {
        return classes.stream()
                .map(JavaClass::reflect)
                .filter(type -> AnnotatedElementUtils.hasAnnotation(type, RestController.class))
                .flatMap(controller -> Arrays.stream(ReflectionUtils.getUniqueDeclaredMethods(controller)))
                .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class));
    }

    static Stream<Method> staffHandlers(JavaClasses classes) {
        return handlers(classes).filter(StaffResponses::isStaff);
    }

    static boolean isStaff(Method handler) {
        return isStaff((AnnotatedElement) handler) || isStaff(handler.getDeclaringClass());
    }

    private static boolean isStaff(AnnotatedElement element) {
        if (AnnotatedElementUtils.hasAnnotation(element, RequireInstanceAdmin.class)
                || AnnotatedElementUtils.hasAnnotation(element, RequireAtLeastWorkspaceAdmin.class)
                || AnnotatedElementUtils.hasAnnotation(element, RequireWorkspaceAdminMembership.class)
                || AnnotatedElementUtils.hasAnnotation(element, RequireWorkspaceOwner.class)) {
            return true;
        }
        PreAuthorize gate = AnnotatedElementUtils.findMergedAnnotation(element, PreAuthorize.class);
        return gate != null
                && (gate.value().contains(INSTANCE_ADMIN_GATE)
                        || WORKSPACE_STAFF_GATE.matcher(gate.value()).find());
    }

    static boolean isProjectType(Class<?> type) {
        return type.getName().startsWith(BASE_PACKAGE);
    }

    static boolean isContainer(Class<?> type) {
        return Iterable.class.isAssignableFrom(type)
                || Map.class.isAssignableFrom(type)
                || Stream.class.isAssignableFrom(type)
                || Optional.class.isAssignableFrom(type)
                || HttpEntity.class.isAssignableFrom(type);
    }

    /** Everything a response reaches through its generics, the fields of project types and their sealed subtypes. */
    static Reach reach(ResolvableType type) {
        Reach reach = new Reach(new LinkedHashSet<>(), new LinkedHashSet<>());
        walk(type, reach, new LinkedHashSet<>());
        return reach;
    }

    private static void walk(ResolvableType type, Reach reach, Set<String> seen) {
        Class<?> raw = type.resolve();
        if (raw == null || !seen.add(type.toString())) return;
        reach.types().add(raw);
        if (raw.isArray()) {
            walk(type.getComponentType(), reach, seen);
            return;
        }
        Arrays.stream(type.getGenerics()).forEach(generic -> walk(generic, reach, seen));
        if (!isProjectType(raw) || raw.isEnum()) return;
        Stream.<Class<?>>iterate(raw, declaring -> declaring != null && isProjectType(declaring), Class::getSuperclass)
                .flatMap(declaring -> Arrays.stream(declaring.getDeclaredFields()))
                .filter(field -> !Modifier.isStatic(field.getModifiers()) && !field.isSynthetic())
                .forEach(field -> {
                    reach.fields().add(field);
                    walk(ResolvableType.forField(field, type), reach, seen);
                });
        Class<?>[] permitted = raw.getPermittedSubclasses();
        if (permitted != null) {
            Arrays.stream(permitted).forEach(subtype -> walk(ResolvableType.forClass(subtype), reach, seen));
        }
    }
}
