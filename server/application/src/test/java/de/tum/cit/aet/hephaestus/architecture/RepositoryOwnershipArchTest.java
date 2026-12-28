package de.tum.cit.aet.hephaestus.architecture;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import jakarta.persistence.Entity;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

/** Modulith permits exposed types and types of open modules. Their entities and repositories still belong to them. */
class RepositoryOwnershipArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldListEachForeignEntityRepositoryOrHiddenType() {
        var modules = ModulithVerificationTest.applicationModules();
        var uses = new HashSet<>(ModulithVerificationTest.hiddenUses());
        for (var module : modules) {
            String source = module.getIdentifier().toString();
            ModulithVerificationTest.dependencies(source)
                    .filter(dependency -> !module.equals(dependency.getTargetModule()))
                    .filter(dependency -> dependency.getTargetType().isAssignableTo(Repository.class))
                    .forEach(dependency -> uses.add(
                            source + " -> " + dependency.getTargetType().getName()));
            for (JavaClass type : module.getBasePackage().stream().toList()) {
                for (Dependency dependency : type.getDirectDependenciesFromSelf()) {
                    JavaClass entity = dependency.getTargetClass();
                    if (!entity.isAnnotatedWith(Entity.class)) continue;
                    modules.getModuleByType(entity.getName())
                            .filter(owner -> !owner.equals(module))
                            .ifPresent(owner -> uses.add(source + " -> " + entity.getName()));
                }
            }
        }
        LegacyBoundaryBaseline.assertMatches("foreign-uses", uses);
    }
}
