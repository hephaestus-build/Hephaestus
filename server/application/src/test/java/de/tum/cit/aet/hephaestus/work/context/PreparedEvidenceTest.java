package de.tum.cit.aet.hephaestus.work.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PreparedEvidenceTest {

    @Test
    void shouldReleaseTheOtherFoldersWhenOneCannotBeReleased() {
        List<String> released = new ArrayList<>();
        AutoCloseable broken = () -> {
            throw new IOException("The folder is in use");
        };
        var evidence =
                new PreparedEvidence(Map.of(), Map.of(), List.of(broken, () -> released.add("the other folder")), null);

        evidence.close();

        assertThat(released).containsExactly("the other folder");
    }
}
