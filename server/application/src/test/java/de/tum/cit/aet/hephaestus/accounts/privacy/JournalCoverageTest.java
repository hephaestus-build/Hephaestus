package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A journal kind is either replayed or has no writer. A kind with a writer and no step would stop every recovery that
 * replays its fact, and a kind in the second set that gains a writer would do the same, silently.
 */
@Tag("unit")
class JournalCoverageTest {
    /** The kinds that no code writes yet. A writer for one of them ships with its recovery step. */
    private static final Set<PrivacyJournalKind> NO_WRITER = EnumSet.of(
            PrivacyJournalKind.SCOPE_ERASED,
            PrivacyJournalKind.GROWTH_DELETED,
            PrivacyJournalKind.SEGMENT_ITEM_FORGOTTEN,
            PrivacyJournalKind.TRANSFER_REVOKED,
            PrivacyJournalKind.RECORD_KEPT_OUT,
            PrivacyJournalKind.SPACE_EXCLUDED,
            PrivacyJournalKind.TRANSFER_RECALLED,
            PrivacyJournalKind.SUPPORT_SHARE_REVOKED,
            PrivacyJournalKind.DRIVER_BINDING_REVOKED,
            PrivacyJournalKind.WORKSPACE_POLICY_NARROWED,
            PrivacyJournalKind.EXPERIMENT_WITHDRAWN,
            PrivacyJournalKind.EXPERIMENT_KEY_DESTROYED);

    /** The files that name every kind without writing one: the enum, its reference rules and the check constraint. */
    private static final List<String> DECLARATIONS =
            List.of("spi/PrivacyJournalKind.java", "PrivacyJournalReferences.java", "db/changelog/");

    @Test
    void shouldGiveEveryKindAStepOrNameItAsHavingNoWriter() {
        for (var kind : PrivacyJournalKind.values()) {
            assertThat(RecoveryOrder.STEPS.contains(kind) ^ NO_WRITER.contains(kind))
                    .as("%s is in the recovery steps or in NO_WRITER, and not in both", kind)
                    .isTrue();
        }
    }

    @Test
    void shouldFindNoWriterForAKindThatNoStepReplays() throws IOException {
        var files = new ArrayList<Path>();
        for (var root : List.of(Path.of("src/main/java"), Path.of("src/main/resources"))) {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile)
                        .filter(file -> {
                            String name = file.toString().replace('\\', '/');
                            return DECLARATIONS.stream().noneMatch(name::contains)
                                    && (name.endsWith(".java") || name.endsWith(".xml") || name.endsWith(".sql"));
                        })
                        .forEach(files::add);
            }
        }
        assertThat(files).as("the scan reads the module's sources").isNotEmpty();
        for (var kind : NO_WRITER) {
            var constant = Pattern.compile("\\b" + kind.name() + "\\b");
            var found = new ArrayList<String>();
            for (var file : files) {
                if (constant.matcher(Files.readString(file)).find()) found.add(file.toString());
            }
            assertThat(found)
                    .as("%s has no writer: add its recovery step with its writer and take it out of NO_WRITER", kind)
                    .isEmpty();
        }
    }
}
