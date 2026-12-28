package de.tum.cit.aet.hephaestus.practices.version;

public enum PracticeDefinitionField {
    NAME("name"),
    REVIEW_ON("reviewOn"),
    APPLIES_WHEN("appliesWhen"),
    ABOUT("about"),
    READS("reads"),
    REVIEWED_BY("reviewedBy"),
    CRITERIA("criteria"),
    SCRIPT("script"),
    SCAN("scan"),
    LINE_NOTES("lineNotes"),
    GUIDANCE("guidance"),
    QUESTIONS("questions");

    private final String key;

    PracticeDefinitionField(String key) {
        this.key = key;
    }

    /** The name of the field in the stored definition. */
    public String key() {
        return key;
    }
}
