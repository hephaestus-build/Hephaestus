package de.tum.cit.aet.hephaestus.integration.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ScmRetainedOccasionEvidenceTest extends BaseUnitTest {

    private static final String PRIVATE_WORDS = "{\"body\": \"private words";

    private final ItemEventService events = mock(ItemEventService.class);
    private final ScmRetainedOccasionEvidence evidence =
            new ScmRetainedOccasionEvidence(events, mock(PersonDataWriteFence.class), new ObjectMapper());

    @Test
    void shouldRefuseAPendingRecordThatCannotBeReadAsAnInvalidStoredRecord() {
        assertThatThrownBy(() -> evidence.complete(PRIVATE_WORDS, new ItemVersion("a".repeat(40), "b".repeat(40))))
                .isInstanceOfSatisfying(ItemCaptureException.class, invalid -> {
                    assertThat(invalid.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID);
                    assertThat(invalid.getMessage()).doesNotContain("private words");
                });
    }

    @Test
    void shouldRefuseAPinnedRecordThatCannotBeReadAsAnInvalidStoredRecordNamedByItsEvent() {
        var item = new ItemRef(7L, 11L, new ItemKind("scm.pull_request"), 5L, null, null);
        var eventId = UUID.randomUUID();
        when(events.evidence(7L, 11L, eventId))
                .thenReturn(new ItemEventService.RetainedEvidence(
                        PRIVATE_WORDS, null, Instant.parse("2026-12-31T00:00:00Z"), "a".repeat(40)));

        assertThatThrownBy(() -> evidence.occasion(item, eventId))
                .isInstanceOfSatisfying(ItemCaptureException.class, invalid -> {
                    assertThat(invalid.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID);
                    assertThat(invalid.getMessage())
                            .isEqualTo("Retained occasion evidence is unreadable: eventId=" + eventId);
                });
    }

    @Test
    void shouldRetryAPendingRecordOfANewerSchemaThatANewerServerWrote() {
        var newer = "{\"schema\": " + (ScmOccasionEvidence.SCHEMA + 1) + ", \"kind\": \"scm.pull_request\"}";

        assertThatThrownBy(() -> evidence.complete(newer, new ItemVersion("a".repeat(40), "b".repeat(40))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        later -> assertThat(later.code()).isEqualTo(ItemCaptureCode.CAPTURE_FAILED));
    }

    @Test
    void shouldRetryAPinnedRecordOfANewerSchemaThatANewerServerWrote() {
        var item = new ItemRef(7L, 11L, new ItemKind("scm.pull_request"), 5L, null, null);
        var eventId = UUID.randomUUID();
        when(events.evidence(7L, 11L, eventId))
                .thenReturn(new ItemEventService.RetainedEvidence(
                        "{\"schema\": " + (ScmOccasionEvidence.SCHEMA + 1) + "}",
                        null,
                        Instant.parse("2026-12-31T00:00:00Z"),
                        "a".repeat(40)));

        assertThatThrownBy(() -> evidence.occasion(item, eventId))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        later -> assertThat(later.code()).isEqualTo(ItemCaptureCode.CAPTURE_FAILED));
    }
}
