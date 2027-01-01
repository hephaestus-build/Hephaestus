package de.tum.cit.aet.hephaestus.context.privacy.entities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.adapter.CapturedVersions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Person;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Sources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class WorkDataOwnerTest extends BaseUnitTest {
    @Test
    void shouldAddTheSourcesOfAPersonWithoutCapturedWork() {
        var person = new PersonScope(7L, List.of(), List.of());
        var work = new WorkDataOwner(
                new PersonDataRows(),
                new ObjectMapper(),
                new PersonDataCatalog.WorkStores[0],
                List.of(
                        holder(person, PersonSourceScope.CONVERSATIONS, 5L, 2L, 5L),
                        holder(person, PersonSourceScope.DOCUMENTS, 11L),
                        holder(person, PersonSourceScope.SCM_SOURCES, 13L),
                        holder(person, PersonSourceScope.CAPTURED_WORK, 19L)),
                mock(CapturedVersions.class));

        assertThat(work.find(new Sources(person)))
                .isEqualTo(new Person(person.withSources(List.of(2L, 5L), List.of(11L), List.of(13L))));
    }

    private static SourcePeople holder(PersonScope person, PersonSourceScope scope, Long... ids) {
        var holder = mock(SourcePeople.class);
        when(holder.scope()).thenReturn(scope);
        lenient().when(holder.sourceIds(person)).thenReturn(List.of(ids));
        return holder;
    }
}
