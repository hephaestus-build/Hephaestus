package de.tum.cit.aet.hephaestus.accounts.account.access;

import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The account has not completed the current transparency notice, so its application data stays closed. */
public final class NoticeRequiredException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    public NoticeRequiredException() {
        super(
                HttpStatus.PRECONDITION_REQUIRED,
                ProblemType.NOTICE_REQUIRED.problem(
                        HttpStatus.PRECONDITION_REQUIRED,
                        "Notice required",
                        "Complete the current transparency notice first"),
                null);
    }
}
