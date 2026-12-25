package de.tum.cit.aet.hephaestus.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import java.lang.reflect.AnnotatedArrayType;
import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Describes the contracts of the modules from their compiled types, for {@code docs/contributor/contracts.json}. */
final class ContractList {
    private ContractList() {}

    /**
     * @param kind "port" if another module implements the interface, otherwise "call"
     * @param calls each method, with what it takes and what it answers
     */
    record Contract(String module, String contract, String kind, List<String> calls) {}

    /** The components of a record, the names of an enum, or the cases of a sealed interface. */
    record Value(String module, String value, List<String> parts) {}

    record All(List<Contract> contracts, List<Value> values) {}

    static All describe(Collection<JavaClass> found, TargetModules modules) {
        var types = found.stream().filter(type -> !type.isAnonymousClass()).toList();
        var contracts = types.stream()
                .filter(JavaClass::isInterface)
                .filter(type -> !type.reflect().isSealed())
                .map(type -> new Contract(
                        module(type, modules),
                        name(type.reflect()),
                        isPort(type, modules) ? "port" : "call",
                        Arrays.stream(type.reflect().getDeclaredMethods())
                                .filter(method -> Modifier.isAbstract(method.getModifiers()))
                                .map(ContractList::call)
                                .sorted()
                                .toList()))
                .sorted(Comparator.comparing(Contract::module).thenComparing(Contract::contract))
                .toList();
        var values = types.stream()
                .filter(type ->
                        type.isRecord() || type.isEnum() || type.reflect().isSealed())
                .map(type -> new Value(module(type, modules), name(type.reflect()), parts(type.reflect())))
                .sorted(Comparator.comparing(Value::module).thenComparing(Value::value))
                .toList();
        return new All(contracts, values);
    }

    private static String module(JavaClass type, TargetModules modules) {
        return modules.moduleOf(type.getName().replaceAll("\\$.*", "")).orElse("");
    }

    private static boolean isPort(JavaClass type, TargetModules modules) {
        return type.getAllSubclasses().stream()
                .filter(HephaestusArchitectureTest::inProduction)
                .anyMatch(implementation -> !module(implementation, modules).equals(module(type, modules)));
    }

    private static String call(Method method) {
        return method.getName()
                + Arrays.stream(method.getParameters())
                        .map(parameter -> parameter.getName() + ": " + text(parameter.getAnnotatedType()))
                        .collect(Collectors.joining(", ", "(", ")"))
                + ": " + text(method.getAnnotatedReturnType());
    }

    private static List<String> parts(Class<?> type) {
        if (type.isEnum())
            return Arrays.stream(type.getEnumConstants())
                    .map(constant -> ((Enum<?>) constant).name())
                    .toList();
        if (type.isSealed())
            return Arrays.stream(type.getPermittedSubclasses())
                    .map(ContractList::name)
                    .toList();
        return Arrays.stream(type.getRecordComponents())
                .map(ContractList::component)
                .toList();
    }

    private static String component(RecordComponent component) {
        return component.getName() + ": " + text(component.getAnnotatedType());
    }

    /** The type without packages, with a question mark where the value can be absent. */
    private static String text(AnnotatedType annotated) {
        Type type = annotated.getType();
        String text = annotated instanceof AnnotatedArrayType array
                ? text(array.getAnnotatedGenericComponentType()) + "[]"
                : type instanceof ParameterizedType parameterized
                        ? name((Class<?>) parameterized.getRawType())
                                + Arrays.stream(((AnnotatedParameterizedType) annotated)
                                                .getAnnotatedActualTypeArguments())
                                        .map(ContractList::text)
                                        .collect(Collectors.joining(", ", "<", ">"))
                        : type instanceof Class<?> plain ? name(plain) : type.getTypeName();
        return annotated.isAnnotationPresent(Nullable.class) ? text + "?" : text;
    }

    private static String name(Class<?> type) {
        return type.getEnclosingClass() == null
                ? type.getSimpleName()
                : name(type.getEnclosingClass()) + "." + type.getSimpleName();
    }
}
