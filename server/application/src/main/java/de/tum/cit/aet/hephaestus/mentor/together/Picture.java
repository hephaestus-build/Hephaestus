package de.tum.cit.aet.hephaestus.mentor.together;

import java.util.List;

/** What is planned, being said and said on an item, as each session on it sees it. */
public record Picture(long n, String revision, List<Problem> problems, List<Entry> entries, List<Advice> advice) {}
