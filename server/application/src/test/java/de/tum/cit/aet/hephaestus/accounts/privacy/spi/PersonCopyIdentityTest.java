package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** A stored receipt keeps these identities as JSON, and releases before {@code onlyNamed} wrote it without the field. */
class PersonCopyIdentityTest extends BaseUnitTest {
    private static final String STORED =
            "{\"providerType\":\"GITLAB\",\"providerOrigin\":\"https://gitlab.example.com\",\"subject\":\"7\",\"teamId\":null";

    private final JsonMapper json = JsonMapper.builder().build();
    private final PersonCopyIdentity wrote = new PersonCopyIdentity("GITLAB", "https://gitlab.example.com", "7", null);

    @Test
    void shouldReadAnIdentityWithoutTheFieldAsOneWithWords() {
        assertThat(json.readValue(STORED + "}", PersonCopyIdentity.class)).isEqualTo(wrote);
        assertThat(json.readValue(STORED + ",\"onlyNamed\":null}", PersonCopyIdentity.class))
                .isEqualTo(wrote);
    }

    @Test
    void shouldWriteTheFieldOnlyForAPersonWhomTheCopyOnlyNames() {
        assertThat(json.readTree(json.writeValueAsString(wrote)).has("onlyNamed"))
                .isFalse();
        assertThat(json.readValue(json.writeValueAsString(wrote.named()), PersonCopyIdentity.class))
                .isEqualTo(wrote.named());
    }

    @Test
    void shouldReadAnIdentityWithoutTheMarkAsOneThatDoesNotKnowWhoMadeTheChange() {
        assertThat(json.readValue(STORED + "}", PersonCopyIdentity.class).madeChange())
                .isNull();
        assertThat(json.readTree(json.writeValueAsString(wrote)).has("madeChange"))
                .isFalse();
        for (var made : List.of(true, false))
            assertThat(json.readValue(json.writeValueAsString(wrote.withMadeChange(made)), PersonCopyIdentity.class)
                            .madeChange())
                    .isEqualTo(made);
    }

    /** Two entries of one person are one, in either order: true comes before null, and null before false. */
    @ParameterizedTest
    @CsvSource({"true,false,true", "true,,true", ",false,", "false,false,false", ",,", "true,true,true"})
    void shouldNameEachPersonOnceWithTheMarkThatCloses(
            @Nullable Boolean one, @Nullable Boolean two, @Nullable Boolean together) {
        var entries = List.of(wrote.withMadeChange(one), wrote.withMadeChange(two));

        assertThat(new HistoryCustody(true, false, entries, List.of(), List.of()).copiedIdentities())
                .containsExactly(wrote.withMadeChange(together));
        assertThat(new HistoryCustody(true, false, entries.reversed(), List.of(), List.of()).copiedIdentities())
                .containsExactly(wrote.withMadeChange(together));
    }

    @Test
    void shouldKeepTheWordsOfAPersonWhomAnotherEntryOnlyNames() {
        var entries = List.of(wrote.named().withMadeChange(true), wrote.withMadeChange(false));

        assertThat(new HistoryCustody(true, false, entries, List.of(), List.of()).copiedIdentities())
                .containsExactly(wrote.withMadeChange(true));
    }

    @Test
    void shouldTellWhoMadeTheChangeOnlyWhenEveryEntryKnowsIt() {
        var other = new PersonCopyIdentity("GITLAB", "https://gitlab.example.com", "8", null);

        assertThat(tellsWhoMadeTheChange(wrote.withMadeChange(false), other.withMadeChange(true)))
                .isTrue();
        assertThat(tellsWhoMadeTheChange(wrote.withMadeChange(false))).isTrue();
        assertThat(tellsWhoMadeTheChange(wrote.withMadeChange(true), other)).isFalse();
        assertThat(tellsWhoMadeTheChange()).isFalse();
    }

    private static boolean tellsWhoMadeTheChange(PersonCopyIdentity... people) {
        return new HistoryCustody(true, false, List.of(people), List.of(), List.of()).tellsWhoMadeTheChange();
    }

    @Test
    void shouldReadTheScopeOfARequestThatAnEarlierReleaseFroze() {
        String scope = """
                {"accountId":3,"identities":[],"userIds":[7],"conversationIds":[],"outlineDocumentIds":[],
                 "scmArtifactIds":[],"derivedJobIds":[]}""";

        assertThat(json.readValue(scope, PersonScope.class))
                .isEqualTo(new PersonScope(3L, List.of(), List.of(7L), List.of()));
    }

    @Test
    void shouldCountEveryoneOfAnIncompleteRecordAsAPersonWithWords() {
        var people = List.of(wrote.named());

        assertThat(new HistoryCustody(true, false, people, List.of(), List.of()).copiedIdentities())
                .containsExactly(wrote.named());
        assertThat(new HistoryCustody(false, false, people, List.of(), List.of()).copiedIdentities())
                .containsExactly(wrote);
    }
}
