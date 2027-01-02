package de.tum.cit.aet.hephaestus.reviews.workflows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;

/** The hash of the runtime's files that this server was built with. A build outside CI says {@code development}. */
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
            var value = new ClassPathResource("review-engine-build")
                    .getContentAsString(StandardCharsets.UTF_8)
                    .strip();
            return new ReviewEngineBuild(value);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
