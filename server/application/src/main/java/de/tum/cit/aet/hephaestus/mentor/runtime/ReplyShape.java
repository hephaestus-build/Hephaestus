package de.tum.cit.aet.hephaestus.mentor.runtime;

/** The schema path and rule of an invalid team reply. The code contains no text or keys from the model. */
public record ReplyShape(Path path, Rule rule) {

    /** The path and the rule as a log writes them, such as {@code body:WRONG_TYPE}. */
    public String code() {
        return path.dotted() + ":" + rule.name();
    }

    /** The top-level part of the reply that a path is in: the label of the metric. */
    public enum Part {
        REPLY("reply"),
        BODY("body"),
        CITATIONS("citations");

        private final String label;

        Part(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * A schema path that the check reads. For a key that is unknown or missing, the path is the object that holds the
     * key, because the key's name is the model's text. {@code []} stands for any element of a list.
     */
    public enum Path {
        /** The reply itself, also when it is no JSON. */
        REPLY("reply", Part.REPLY),
        BODY("body", Part.BODY),
        CITATIONS("citations", Part.CITATIONS);

        private final String dotted;
        private final Part part;

        Path(String dotted, Part part) {
            this.dotted = dotted;
            this.part = part;
        }

        public String dotted() {
            return dotted;
        }

        public Part part() {
            return part;
        }
    }

    /** The rule that the value at the path breaks. */
    public enum Rule {
        /** The reply does not parse as JSON. */
        NOT_JSON,
        /**
         * The object holds a key that the schema does not list. Reported before a missing key, except for the key that
         * names the entry, a revisit's decision or a guidance change's practice, which is checked first.
         */
        UNKNOWN_KEY,
        /** The object lacks a key that the schema requires. */
        MISSING_KEY,
        /** The value is not of the schema's type, such as a string where a list belongs. */
        WRONG_TYPE,
        /**
         * The value is not in its form: an id that is not a canonical UUID in lower case, whatever its JSON type, or
         * text that is blank or cannot be stored.
         */
        WRONG_FORM,
        /** A value that must be one of a fixed set is not one that the check knows. */
        UNKNOWN_VALUE,
        /** A count or a length is past its limit, or a number is past the long range. */
        OUT_OF_RANGE,
        /** A value that must be unique is given twice. */
        DUPLICATE,
        /** The value is present where the rest of the object does not allow it: parts on a conclusion that has none. */
        NOT_ALLOWED
    }
}
