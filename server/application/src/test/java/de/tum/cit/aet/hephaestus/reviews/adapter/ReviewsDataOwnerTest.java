package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Person;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Sources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ReviewsDataOwnerTest extends BaseUnitTest {
    @Test
    void shouldKeepTheKnownEvidenceOfAPersonAndAddWhatIsFoundNow() {
        UUID known = new UUID(0, 1);
        UUID found = new UUID(0, 2);
        UUID named = new UUID(0, 4);
        UUID result = new UUID(0, 3);
        var person = new PersonScope(7L, List.of(), List.of()).withEvidence(List.of(known), List.of());
        var folders = mock(EvidenceFolderPersonDataCatalog.class);
        var people = mock(ReviewPeoplePersonDataCatalog.class);
        when(people.contributors()).thenReturn(stores("review_person"));
        var occasions = mock(ReviewOccasionPersonDataCatalog.class);
        var stores = stores(
                "person_evidence_copy",
                "review_attempt_input",
                "review_step",
                "calibration_capture",
                "calibration_file");
        var occasion = stores("review_occasion");
        when(folders.contributors()).thenReturn(stores);
        when(occasions.contributors()).thenReturn(occasion);
        when(folders.jobsContaining(person)).thenReturn(Set.of(found, known));
        when(folders.jobsNaming(person)).thenReturn(Set.of(named, found));
        when(folders.resultsWithoutMakers(person)).thenReturn(Set.of(result));
        var reviews = new ReviewsDataOwner(
                new ObjectMapper(), folders, people, occasions, mock(BoardReviewExportAdapter.class));

        assertThat(reviews.find(new Sources(person)))
                .isEqualTo(new Person(person.withEvidence(List.of(known, found, named), List.of(result))));
    }

    private static List<PersonDataContributor> stores(String... names) {
        return Stream.of(names)
                .map(name -> {
                    PersonDataContributor store = mock(PersonDataCatalog.Store.class);
                    when(store.store()).thenReturn(name);
                    return store;
                })
                .toList();
    }
}
