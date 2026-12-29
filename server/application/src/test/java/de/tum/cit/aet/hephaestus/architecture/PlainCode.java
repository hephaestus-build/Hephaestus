package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.domain.JavaWildcardType;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What a contract and a rule may be made of. A contract is the package {@code contract} of a module: other modules call
 * it, and code in another language could. The rules of a module are its package {@code rules}: they decide from the
 * values that they get, so a test needs no Spring and no database.
 */
final class PlainCode {
    private static final Set<String> VALUES = Stream.of(
                    void.class,
                    boolean.class,
                    int.class,
                    long.class,
                    double.class,
                    Boolean.class,
                    Integer.class,
                    Long.class,
                    Double.class,
                    String.class,
                    BigDecimal.class,
                    Duration.class,
                    Instant.class,
                    LocalDate.class,
                    ZoneId.class,
                    UUID.class,
                    Collection.class,
                    List.class,
                    Set.class,
                    Map.class,
                    Optional.class,
                    BooleanSupplier.class)
            .map(Class::getName)
            .collect(Collectors.toSet());

    /** The packages of Java that only calculate. */
    private static final Set<String> PLAIN_PACKAGES = Set.of(
            "java.math",
            "java.time",
            "java.time.chrono",
            "java.time.format",
            "java.time.temporal",
            "java.util.function",
            "java.util.regex",
            "java.util.stream");

    /**
     * The types of {@code java.lang} and {@code java.util} that only calculate. Those packages also hold types that read
     * a file, the clock or the machine, so a type that is not here is refused. An exception is always permitted.
     */
    private static final Set<String> PLAIN_TYPES = Stream.concat(
                    Stream.of("Boolean Byte CharSequence Character Comparable Deprecated Double Enum Float"
                                    + " FunctionalInterface Integer Iterable Long Math Number Object Override"
                                    + " Record SafeVarargs Short String StringBuilder SuppressWarnings Void")
                            .flatMap(names -> Stream.of(names.split(" ")))
                            .map(name -> "java.lang." + name),
                    Stream.of("ArrayDeque ArrayList Arrays BitSet Collection Collections Comparator Currency Deque"
                                    + " EnumMap EnumSet HashMap HashSet HexFormat Iterator LinkedHashMap"
                                    + " LinkedHashSet List ListIterator Locale Map Map$Entry NavigableMap"
                                    + " NavigableSet Objects Optional OptionalDouble OptionalInt OptionalLong"
                                    + " PriorityQueue Queue SequencedCollection SequencedMap SequencedSet Set"
                                    + " SortedMap SortedSet StringJoiner TreeMap TreeSet UUID")
                            .flatMap(names -> Stream.of(names.split(" ")))
                            .map(name -> "java.util." + name))
            .collect(Collectors.toSet());

    /** The types of the plain packages that tell the time. */
    private static final Set<String> CLOCKS = Set.of("java.time.Clock", "java.time.InstantSource");

    /** Calls of any type of {@code java.time} that read the clock or the time zone of the machine. */
    private static final Set<String> TIME_CALLS = Set.of("now", "dateNow", "systemDefault");

    /** Calls of other plain types whose answer does not follow from what the rule got. */
    private static final Set<String> HIDDEN_INPUTS = Set.of(
            "java.lang.Boolean.getBoolean",
            "java.lang.Integer.getInteger",
            "java.lang.Long.getLong",
            "java.lang.Math.random",
            "java.util.Collections.shuffle",
            "java.util.Locale.getDefault",
            "java.util.UUID.randomUUID");

    private static final Pattern CONTRACT = packages("contract");

    private PlainCode() {}

    private static Pattern packages(String folder) {
        return Pattern.compile(Pattern.quote(BASE_PACKAGE) + "\\.\\w+\\." + folder + "(?:\\..*)?");
    }

    /** The types of this package of each module, and of the packages below it. */
    static List<JavaClass> below(String folder, JavaClasses classes) {
        var packages = packages(folder);
        return classes.stream()
                .filter(type -> packages.matcher(type.getPackageName()).matches()
                        && !type.getSimpleName().equals("package-info"))
                .toList();
    }

    /** Why this type is no part of a contract. */
    static List<String> contractProblems(JavaClass type) {
        var problems = new ArrayList<>(foreign(type, other -> carries(type.getPackageName(), other.getPackageName())));
        problems.addAll(hiddenInputs(type));
        // The compiler makes such a class for a constant with a body, and for a switch over an enum.
        if (type.isAnonymousClass())
            return problems.stream().distinct().sorted().toList();
        if (type.isAnnotation() || !(type.isInterface() || type.isRecord() || type.isEnum()))
            problems.add(type.getName() + " is no interface, record or enum");
        // The list shows only the calls that the contract itself declares.
        type.getRawInterfaces().stream()
                .filter(parent -> !parent.getPackageName().equals(type.getPackageName()))
                .forEach(parent -> problems.add(type.getName() + " extends " + parent.getName()));
        for (JavaMethod method : type.getMethods()) {
            if (method.getModifiers().contains(JavaModifier.SYNTHETIC)
                    || method.getModifiers().contains(JavaModifier.PRIVATE)
                    || method.getName().equals("equals")) continue;
            if (!method.getThrowsClause().isEmpty()) problems.add(method.getFullName() + " answers with an exception");
            var carried = Stream.concat(Stream.of(method.getReturnType()), method.getParameterTypes().stream())
                    .toList();
            if (carried.stream().anyMatch(PlainCode::isOpen))
                problems.add(method.getFullName() + " does not say what it carries");
            carried.stream()
                    .map(JavaType::getAllInvolvedRawTypes)
                    .flatMap(Set::stream)
                    .map(JavaClass::getBaseComponentType)
                    .filter(value -> !isValue(value, type))
                    .forEach(value -> problems.add(method.getFullName() + " carries " + value.getName()));
        }
        return problems.stream().distinct().sorted().toList();
    }

    /** A collection of any type, such as {@code List<?>}. */
    private static boolean isOpen(JavaType type) {
        return type instanceof JavaWildcardType
                || (type instanceof JavaParameterizedType generic
                        && generic.getActualTypeArguments().stream().anyMatch(PlainCode::isOpen));
    }

    private static boolean isValue(JavaClass value, JavaClass contract) {
        return VALUES.contains(value.getName()) || carries(contract.getPackageName(), value.getPackageName());
    }

    /** A tool can use the values of its module, but the module and its other tools cannot depend on that tool. */
    static boolean carries(String contract, String value) {
        return contract.equals(value)
                || (value.matches(Pattern.quote(BASE_PACKAGE) + "\\.\\w+\\.contract")
                        && contract.startsWith(value + ".")
                        && contract.lastIndexOf('.') == value.length());
    }

    /** Why this type is no plain rule. It may take the values of any contract, but a call can load rows. */
    static List<String> ruleProblems(JavaClass type) {
        var problems = new ArrayList<>(foreign(
                type,
                other -> CONTRACT.matcher(other.getPackageName()).matches()
                        && (!other.isInterface() || other.reflect().isSealed())));
        problems.addAll(hiddenInputs(type));
        return problems.stream().distinct().sorted().toList();
    }

    private static List<String> hiddenInputs(JavaClass type) {
        var problems = new ArrayList<String>();
        for (JavaAccess<?> access : type.getAccessesFromSelf()) {
            String owner = access.getTargetOwner().getName();
            boolean time = owner.startsWith("java.time.") && TIME_CALLS.contains(access.getName());
            if (time || HIDDEN_INPUTS.contains(owner + "." + access.getName()))
                problems.add(access.getOrigin().getFullName() + " asks " + owner + "." + access.getName());
        }
        return problems;
    }

    /** Each type that this one depends on outside its package and the plain part of the JDK. */
    private static List<String> foreign(JavaClass type, Predicate<JavaClass> permitted) {
        return type.getDirectDependenciesFromSelf().stream()
                .map(Dependency::getTargetClass)
                .map(JavaClass::getBaseComponentType)
                .filter(other -> !other.isPrimitive()
                        && !other.getPackageName().equals(type.getPackageName())
                        && !other.getPackageName().equals("org.jspecify.annotations")
                        && !isPlain(other)
                        && !permitted.test(other))
                .map(other -> type.getName() + " uses " + other.getName())
                .toList();
    }

    private static boolean isPlain(JavaClass type) {
        String inPackage = type.getPackageName();
        return (PLAIN_PACKAGES.contains(inPackage) && !CLOCKS.contains(type.getName()))
                || PLAIN_TYPES.contains(type.getName())
                || (Set.of("java.lang", "java.util").contains(inPackage) && type.isAssignableTo(Throwable.class));
    }
}
