package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One synthetic provider exchange and the ordered observations made at the core boundary. */
public final class AdapterReplay {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final String base;
    private final JsonNode recording;
    private final Map<String, Object> observations = new LinkedHashMap<>();

    public AdapterReplay(IntegrationKind kind, String scenario) throws IOException {
        base = "adapter-kit/" + kind.name().toLowerCase(Locale.ROOT) + "/" + scenario;
        recording = read(base + ".derived.json");
        var header = recording.required("header");
        assertThat(header.required("provider").asString()).isEqualTo(kind.name());
        for (String field : new String[] {"apiVersion", "date", "scrubber"}) {
            assertThat(header.required(field).asString()).isNotBlank();
        }
    }

    public record Webhook(Map<String, String> headers, JsonNode body) {}

    public Webhook webhook(String name) {
        return JSON.treeToValue(recording.required("webhooks").required(name), Webhook.class);
    }

    public record Response(int status, Map<String, String> headers, JsonNode body) {}

    public Response response(String name) {
        return JSON.treeToValue(recording.required("responses").required(name), Response.class);
    }

    public void observe(String step, Object value) {
        assertThat(observations.putIfAbsent(step, value))
                .as("duplicate step %s", step)
                .isNull();
    }

    public void verify() throws IOException {
        String golden = base + ".golden.json";
        JsonNode actual = JSON.valueToTree(observations);
        if ("1".equals(System.getenv("UPDATE_ADAPTER_GOLDENS"))) {
            Path file = Path.of("src/test/resources", golden);
            if (!Files.exists(file) || !actual.equals(JSON.readTree(Files.readString(file)))) {
                Files.writeString(file, actual.toPrettyString() + "\n");
            }
            return;
        }
        assertThat(actual).as(golden).isEqualTo(read(golden));
    }

    private static JsonNode read(String resource) throws IOException {
        return JSON.readTree(new ClassPathResource(resource).getContentAsByteArray());
    }
}
