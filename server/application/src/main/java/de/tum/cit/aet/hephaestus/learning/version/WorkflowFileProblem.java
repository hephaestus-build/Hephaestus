package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;

public final class WorkflowFileProblem extends InvalidInputException {
    private static final long serialVersionUID = 1L;

    private final String file;
    private final int line;
    private final int column;

    WorkflowFileProblem(String file, String source, int offset, String message) {
        super(message);
        this.file = file;
        String before = source.substring(0, Math.clamp(offset, 0, source.length()));
        this.line = 1 + (int) before.chars().filter(c -> c == '\n').count();
        this.column = before.length() - before.lastIndexOf('\n');
    }

    public String file() {
        return file;
    }

    public int line() {
        return line;
    }

    public int column() {
        return column;
    }
}
