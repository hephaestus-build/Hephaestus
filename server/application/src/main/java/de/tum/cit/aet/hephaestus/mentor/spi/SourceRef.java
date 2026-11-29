package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * A source that the mentor reads, by reference (ADR 0163): its kind, its id, its own version identity and the scope
 * that its reader checks it under. It carries no content, so a reader decides at each use what it may show.
 */
public record SourceRef(String kind, String id, String revision, SourceScope scope) {
    @Override
    public String toString() {
        return "SourceRef";
    }
}
