package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter.Measurement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;

/** Reads the same page as the staff endpoints, with the SQL of the read in one snapshot. */
public abstract class StaffCheckReads extends BaseIntegrationTest {
    private static final Scope EVERYONE = new Scope(false, null);
    private static final Instant SINCE = Instant.now().minus(90, ChronoUnit.DAYS);

    @Autowired
    private QuestionRepository rows;

    @Autowired
    private CheckSummaryRepository summaries;

    @Autowired
    private SqlStatementCounter sql;

    @Autowired
    private CheckReaders.Snapshot snapshot;

    protected Measurement<List<UUID>> answers(long workspace, long reader, long question) {
        return repository(() -> rows.answers(workspace, reader, EVERYONE, question, SINCE, null, 33).stream()
                .map(QuestionRepository.Answer::review)
                .toList());
    }

    protected Measurement<List<Long>> questions(long workspace, long reader) {
        return repository(() -> summaries.pieces(workspace, reader, EVERYONE, SINCE).stream()
                .map(piece -> piece.question().criterion())
                .distinct()
                .toList());
    }

    protected Measurement<List<UUID>> findings(long workspace, long reader, @Nullable Set<Long> entries) {
        return repository(() -> rows.findings(workspace, reader, EVERYONE, entries, SINCE, null, 33).stream()
                .map(QuestionRepository.Finding::review)
                .toList());
    }

    private <T> Measurement<T> repository(Supplier<T> read) {
        return snapshot.read(() -> sql.measure(read));
    }
}
