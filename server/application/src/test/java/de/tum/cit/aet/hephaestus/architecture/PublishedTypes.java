package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.hibernate.annotations.CompositeType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.RepositoryDefinition;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;

/** What the modules publish to each other, as Modulith reads it. The platform is not a module. */
final class PublishedTypes {
    private static final Set<String> NAMES = all().map(JavaClass::getName).collect(Collectors.toSet());

    /**
     * The published contracts and values, wherever they lie, and those of a folder called {@code spi} that its module
     * still hides.
     */
    static final DescribedPredicate<JavaClass> PORTS = DescribedPredicate.describe(
            "are contracts that a module publishes or keeps in a folder called spi",
            type -> (NAMES.contains(type.getName()) || type.getPackageName().matches(".*\\.spi(\\..*)?"))
                    && isContract(type));

    /** A public contract or value that Modulith exposes, including values nested in a utility class. */
    static final DescribedPredicate<JavaClass> PUBLISHED_VALUES = DescribedPredicate.describe(
            "published interfaces and values", type -> NAMES.contains(type.getName()) && isValue(type));

    /** The interfaces among them that a module can implement or call. */
    static final DescribedPredicate<JavaClass> PORT_INTERFACES = PORTS.and(
            DescribedPredicate.describe("are no annotations", type -> type.isInterface() && !type.isAnnotation()));

    private static Stream<JavaClass> all() {
        return ModulithVerificationTest.applicationModules().stream()
                .filter(module -> !module.getIdentifier().toString().equals("platform"))
                .flatMap(module -> module.getNamedInterfaces().stream())
                .flatMap(named -> named.asJavaClasses())
                .filter(PublishedTypes::isVisible);
    }

    /** Java hides a member of a package-private type, also when the member itself is public. */
    private static boolean isVisible(JavaClass type) {
        return type.getEnclosingClass()
                .map(outer -> outer.getModifiers().contains(JavaModifier.PUBLIC) && isVisible(outer))
                .orElse(true);
    }

    /** A type inside a published bean goes with the bean. */
    private static boolean isContract(JavaClass type) {
        return isValue(type)
                && type.getEnclosingClass().map(PublishedTypes::isContract).orElse(true);
    }

    /**
     * The declared types of the JSON columns, also of one that a composite type writes, not the types inside them. An
     * enum there is stored as in a plain column, so it stays a value.
     */
    private static final Set<String> STORED_AS_JSON = HephaestusArchitectureTest.classes.stream()
            .flatMap(type -> type.getFields().stream())
            .filter(field -> field.isAnnotatedWith(CompositeType.class)
                    || field.tryGetAnnotationOfType(JdbcTypeCode.class)
                            .filter(code -> code.value() == SqlTypes.JSON)
                            .isPresent())
            .flatMap(field -> field.getType().getAllInvolvedRawTypes().stream())
            .filter(type -> !type.isEnum())
            .map(JavaClass::getName)
            .collect(Collectors.toSet());

    /** The interfaces that Spring Data implements over a row. A record that a query fills is a value. */
    private static final Set<String> PROJECTIONS = projections();

    private static boolean isRepository(JavaClass type) {
        return type.isAssignableTo(Repository.class) || type.isAnnotatedWith(RepositoryDefinition.class);
    }

    private static Set<String> projections() {
        Set<JavaClass> found = new HashSet<>();
        HephaestusArchitectureTest.classes.stream()
                .filter(PublishedTypes::isRepository)
                .forEach(type -> addProjections(type, found));
        return found.stream().map(JavaClass::getName).collect(Collectors.toSet());
    }

    /** A getter of a projection can return another one. Java code implements a default method, not Spring Data. */
    private static void addProjections(JavaClass type, Set<JavaClass> found) {
        type.getAllMethods().stream()
                .filter(method -> method.getModifiers().contains(JavaModifier.ABSTRACT))
                .flatMap(method -> method.getReturnType().getAllInvolvedRawTypes().stream())
                .filter(returned ->
                        returned.isInterface() && returned.getPackageName().startsWith(BASE_PACKAGE))
                .filter(found::add)
                .forEach(returned -> addProjections(returned, found));
    }

    private static boolean isValue(JavaClass type) {
        if (type.isAnnotation()) return true;
        return (type.isInterface() || type.isEnum() || type.isRecord() || type.isAssignableTo(Throwable.class))
                && !type.isAnnotatedWith(Entity.class)
                && !type.isAnnotatedWith(MappedSuperclass.class)
                && !type.isAnnotatedWith(Embeddable.class)
                && !isRepository(type)
                && !type.isAnnotatedWith(org.springframework.stereotype.Repository.class)
                && !type.isMetaAnnotatedWith(Controller.class)
                && !type.isMetaAnnotatedWith(Component.class)
                && !type.isMetaAnnotatedWith(ConfigurationProperties.class)
                && !STORED_AS_JSON.contains(type.getName())
                && !PROJECTIONS.contains(type.getName());
    }

    private PublishedTypes() {}
}
