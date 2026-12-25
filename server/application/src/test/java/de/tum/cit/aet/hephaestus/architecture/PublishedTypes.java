package de.tum.cit.aet.hephaestus.architecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What the modules publish to each other, as Modulith reads it. The platform is not a module. */
final class PublishedTypes {
    private static final Set<String> NAMES = all().map(JavaClass::getName).collect(Collectors.toSet());

    /**
     * The published contracts and values, wherever they lie, and those of a folder called {@code spi} that its module
     * still hides. {@link PublishedTypesArchTest} counts the other published types as debt, each with what it is.
     */
    static final DescribedPredicate<JavaClass> PORTS = DescribedPredicate.describe(
            "are contracts that a module publishes or keeps in a folder called spi",
            type -> (NAMES.contains(type.getName()) || type.getPackageName().matches(".*\\.spi(\\..*)?"))
                    && isContract(type));

    /** The interfaces among them that a module can implement or call. */
    static final DescribedPredicate<JavaClass> PORT_INTERFACES = PORTS.and(
            DescribedPredicate.describe("are no annotations", type -> type.isInterface() && !type.isAnnotation()));

    static Stream<JavaClass> all() {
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
        return PublishedTypesArchTest.refusal(type).isEmpty()
                && type.getEnclosingClass().map(PublishedTypes::isContract).orElse(true);
    }

    private PublishedTypes() {}
}
