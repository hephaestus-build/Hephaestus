package de.tum.cit.aet.hephaestus.work.submission.document;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.Set;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.PessimisticLockingFailureException;

/** What the submission of a team's work and the capture of a member's work share. */
public final class SubmittedDocuments {
    /** Lock timeout and deadlock: the statement lost to another writer, and the same request can pass later. */
    private static final Set<String> LOST_TO_A_WRITER = Set.of("55P03", "40P01");

    /** The longest that a team's submitted content stays, counted from the day it was stored. */
    public static final int RETENTION_DAYS = 365;

    /** How long the content that one member captured stays, counted from its capture. */
    public static final int CAPTURE_RETENTION_DAYS = 90;

    private SubmittedDocuments() {}

    public static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is a required JDK algorithm", e);
        }
    }

    public static boolean lostToAnotherWriter(RuntimeException failure) {
        return failure instanceof PessimisticLockingFailureException
                || (NestedExceptionUtils.getMostSpecificCause(failure) instanceof SQLException cause
                        && LOST_TO_A_WRITER.contains(cause.getSQLState()));
    }
}
