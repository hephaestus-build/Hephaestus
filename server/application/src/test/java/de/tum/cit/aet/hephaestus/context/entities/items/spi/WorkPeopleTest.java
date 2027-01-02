package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Role;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkPeopleTest extends BaseUnitTest {
    @Mock
    private ToolWorkPeople first;

    @Mock
    private ToolWorkPeople second;

    @Test
    void shouldJoinThePeopleOfAllTools() {
        when(first.roles(List.of(7L), Set.of(Part.AUTHOR))).thenReturn(List.of());
        when(second.roles(List.of(7L), Set.of(Part.AUTHOR)))
                .thenReturn(List.of(new Role(7, 70, new PersonIdentity(1L, "700", null))));

        assertThat(new WorkPeople(List.of(first, second)).usersOf(7, Part.AUTHOR))
                .containsExactly(70L);
    }

    @Test
    void shouldAskNoToolAboutNoWork() {
        assertThat(new WorkPeople(List.of(first)).stored(List.of())).isEmpty();
        verifyNoInteractions(first);
    }
}
