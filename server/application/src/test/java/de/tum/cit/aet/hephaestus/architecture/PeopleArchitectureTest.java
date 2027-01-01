package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import java.util.Collection;
import org.junit.jupiter.api.Test;

class PeopleArchitectureTest extends HephaestusArchitectureTest {
    @Test
    void shouldPublishOneInterfaceForPeople() {
        assertThat(classes.stream()
                        .filter(type -> type.getPackageName().equals(People.class.getPackageName()))
                        .filter(JavaClass::isInterface)
                        .filter(type -> type.getModifiers().contains(JavaModifier.PUBLIC))
                        .map(JavaClass::getName)
                        .toList())
                .containsExactly(People.class.getName());
    }

    @Test
    void shouldPublishOnlyTheFourAccountReadsThroughPeople() throws NoSuchMethodException {
        assertThat(People.class.getMethods())
                .containsExactlyInAnyOrder(
                        People.class.getMethod("find", long.class),
                        People.class.getMethod("findAll", Collection.class),
                        People.class.getMethod("timeZone", long.class),
                        People.class.getMethod("activeInstanceAdmin", long.class));
    }
}
