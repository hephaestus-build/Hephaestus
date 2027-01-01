package de.tum.cit.aet.hephaestus.context.evidence;

/** The names of what a look of a session showed. A session records them, and an erasure ends what rests on them. */
public final class Looked {
    private static final String CODE = "code:";

    private Looked() {}

    public static String item(long itemId) {
        return Long.toString(itemId);
    }

    /** A look in this workspace of which nobody can say what it showed. It can have shown the work of anybody there. */
    public static String unknown(long workspaceId) {
        return "unknown:" + workspaceId;
    }

    /**
     * The code or the history of a repository. A session reads them through a change, and they hold the work of more people
     * than that change names.
     *
     * @param repositoryItemId the item of the repository, not the row of the tool
     */
    public static String code(long repositoryItemId) {
        return CODE + repositoryItemId;
    }

    public static boolean isCode(String name) {
        return name.startsWith(CODE);
    }
}
