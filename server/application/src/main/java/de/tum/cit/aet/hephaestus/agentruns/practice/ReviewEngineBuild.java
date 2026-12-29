package de.tum.cit.aet.hephaestus.agentruns.practice;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.modulith.NamedInterface;

/** The same build is baked into the sandbox image and the server JAR. */
@NamedInterface(name = "sandbox", propagate = false)
public record ReviewEngineBuild(String digest) {
    public static final ReviewEngineBuild CURRENT = read();

    public ReviewEngineBuild {
        if (!valid(digest)) throw new IllegalArgumentException("Invalid review engine build");
    }

    public static boolean valid(String value) {
        return value.equals("development") || value.matches("[0-9a-f]{64}");
    }

    private static ReviewEngineBuild read() {
        try {
            var value = new ClassPathResource("agent/review-engine-build")
                    .getContentAsString(StandardCharsets.UTF_8)
                    .strip();
            return new ReviewEngineBuild(value);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
