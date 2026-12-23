package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/** A fact about a deleted login provider names its internal ID, and nothing that an admin configured. */
class PrivacyJournalLoginProviderReferencesTest extends BaseUnitTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private Map<String, Object> read(String refs) {
        Map<String, Object> parsed = PrivacyJournalReferences.parse(mapper.readTree(refs), mapper.reader());
        PrivacyJournalReferences.validate(PrivacyJournalKind.LOGIN_PROVIDER_DELETED, parsed);
        return parsed;
    }

    @Test
    void shouldNameTheProviderInTheJournalEvent() {
        assertThat(PrivacyJournalReferences.logTargetIds(read("{\"loginProviderId\":7}")))
                .isEqualTo(Map.of("loginProviderId", 7L));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"loginProviderId\":0}",
                "{\"loginProviderId\":1.5}",
                "{\"loginProviderId\":\"7\"}",
                "{\"loginProviderId\":7,\"accountId\":1}",
            })
    void shouldRefuseAFactThatDoesNotNameExactlyOneProvider(String refs) {
        assertThatThrownBy(() -> read(refs)).isInstanceOf(IllegalArgumentException.class);
    }
}
