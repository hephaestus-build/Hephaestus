package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.RepositoryDefinition;
import org.springframework.transaction.annotation.Transactional;

@Tag("architecture")
class RepositoryTransactionArchTest extends HephaestusArchitectureTest {
    // Even a repository for an installation table can join an organization table in a query.
    @Test
    void repositoryQueriesBindTheOrganizationAndWritesOverrideTheReadOnlyDefault() {
        var violations = new ArrayList<String>();
        for (var type : classes) {
            if (!type.isInterface()
                    || !(type.isAssignableTo(Repository.class) || type.isAnnotatedWith(RepositoryDefinition.class))) {
                continue;
            }
            var repository = type.reflect();
            var defaults = repository.getDeclaredAnnotation(Transactional.class);
            if (defaults == null || !defaults.readOnly()) violations.add(type.getName());
            for (var method : repository.getDeclaredMethods()) {
                if (!method.isAnnotationPresent(Modifying.class)) continue;
                var transaction = method.getDeclaredAnnotation(Transactional.class);
                if (transaction == null || transaction.readOnly()) {
                    violations.add(type.getName() + "." + method.getName());
                }
            }
        }
        assertThat(violations).isEmpty();
    }
}
