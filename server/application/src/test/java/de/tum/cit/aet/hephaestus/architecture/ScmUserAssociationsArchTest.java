package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaField;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import org.junit.jupiter.api.Test;

class ScmUserAssociationsArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldKeepWorkCollectionsOffSharedScmUsers() {
        // ScmMemberRepository still fetches memberships for callers that filter teams by workspace.
        var collections = classes.get(User.class).getFields().stream()
                .filter(field -> field.isAnnotatedWith(OneToMany.class) || field.isAnnotatedWith(ManyToMany.class))
                .map(JavaField::getName)
                .toList();
        assertThat(collections)
                .as("A provider user spans workspaces. Query work through the workspace's repositories.")
                .containsExactly("teamMemberships");
    }
}
