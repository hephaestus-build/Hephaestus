package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The associated data of a stored credential names nothing, and one changed character makes the credential unreadable.
 * So only {@link Connection} has the text, and it gives it to the encryption alone.
 */
@Tag("architecture")
class CredentialsAssociatedDataTest {
    private static final Path SOURCES = Path.of("src/main/java");
    private static final Pattern NAME = Pattern.compile("(?i)credentials_?associated_?data");

    @Test
    void shouldNameTheAssociatedDataOnlyWhereACredentialIsEncryptedAndDecrypted() throws IOException {
        try (var files = Files.walk(SOURCES)) {
            var readers = files.filter(path -> path.toString().endsWith(".java"))
                    .filter(CredentialsAssociatedDataTest::namesIt)
                    .map(path -> path.getFileName().toString())
                    .toList();
            assertThat(readers).containsExactly("Connection.java");
        }
        assertThat(List.of(Connection.class.getMethods()))
                .as("a public method would give the text to other readers")
                .noneMatch(method -> NAME.matcher(method.getName()).find());
    }

    private static boolean namesIt(Path source) {
        try {
            return NAME.matcher(Files.readString(source)).find();
        } catch (IOException unreadable) {
            throw new IllegalStateException(unreadable);
        }
    }
}
