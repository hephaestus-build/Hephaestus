package de.tum.cit.aet.hephaestus.context.actions.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

@Tag("unit")
class PostedMarkerGoldenTest {
    private static final String LANE = "0123456789abcdef0123456789abcdef01234567";
    private static final String KEY = "work:v1:abcdef0123456789abcdef0123456789abcdef01";

    @Test
    void shouldReadNoWorkMarkerWhenTheNoteHasOnlyACopyId() throws IOException {
        String note = new ClassPathResource("feedback/markers/copy-id.txt").getContentAsString(StandardCharsets.UTF_8);

        assertThat(DeliveryKeys.trailingWorkMarkers(note)).isEmpty();
    }

    @Test
    void shouldReadTheLaneGenerationKeyAndPartWhenTheNoteHasAWorkMarker() throws IOException {
        String note = new ClassPathResource("feedback/markers/work-v1.txt").getContentAsString(StandardCharsets.UTF_8);

        assertThat(DeliveryKeys.trailingWorkMarkers(note))
                .containsExactly(new DeliveryKeys.WorkMarker(LANE, 12, KEY, "line-3"));
    }
}
