package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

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

    @RestControllerAdvice
    static class Advice {
        @ExceptionHandler(WorkflowFileProblem.class)
        ProblemDetail workflowFile(WorkflowFileProblem error) {
            var problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, error.getMessage());
            problem.setProperty("file", error.file);
            problem.setProperty("line", error.line);
            problem.setProperty("column", error.column);
            problem.setProperty("message", error.getMessage());
            return problem;
        }
    }
}
