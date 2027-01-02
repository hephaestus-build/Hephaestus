package de.tum.cit.aet.hephaestus.mentoring.conversations;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Private answers that the person can still read in the app, by delivery receipt. */
public interface DeliveredAnswers {
    record Answer(String text, Instant at) {}

    Map<String, Answer> read(long workspace, long account, List<String> receipts);
}
