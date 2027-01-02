package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Person;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Sources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.ReviewStores;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.UnattributedChecks;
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
        UUID result = new UUID(0, 3);
        var person = new PersonScope(7L, List.of(), List.of()).withEvidence(List.of(known), List.of());
        var cases = mock(CasePersonDataCatalog.class);
        var people = mock(ReviewPeoplePersonDataCatalog.class);
        var reviewers = stores(
                "review_person",
                "review_target",
                "evidence_author",
                "check_person",
                "evidence_person",
                "dispute_created_actor",
                "dispute_decided_actor",
                "evaluator_output_actor");
        when(people.contributors()).thenReturn(reviewers);
        var occasions = mock(ReviewOccasionPersonDataCatalog.class);
        var stores = stores("evaluation_case");
        var unattributed = mock(UnattributedChecks.class);
        var occasion = stores("review_occasion");
        when(cases.contributors()).thenReturn(stores);
        when(occasions.contributors()).thenReturn(occasion);
        when(unattributed.of(person)).thenReturn(Set.of(result));
        var reviews = new ReviewsDataOwner(
                new PersonDataRows(),
                new ObjectMapper(),
                new ReviewStores[] {cases, people, occasions},
                unattributed,
                mock(BoardReviewExportAdapter.class));

        assertThat(reviews.find(new Sources(person)))
                .isEqualTo(new Person(person.withEvidence(List.of(known), List.of(result))));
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
