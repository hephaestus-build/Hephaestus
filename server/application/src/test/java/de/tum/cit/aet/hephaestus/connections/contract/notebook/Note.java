package de.tum.cit.aet.hephaestus.connections.contract.notebook;

import java.time.Instant;

public record Note(
        String id, String book, String author, String text, Instant changed, String revision, boolean published) {}
