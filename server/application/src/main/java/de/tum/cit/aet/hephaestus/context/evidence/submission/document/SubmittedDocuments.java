package de.tum.cit.aet.hephaestus.context.evidence.submission.document;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.Set;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.PessimisticLockingFailureException;

/** What the capture of a board and its reader share. */
public final class SubmittedDocuments {
    /** Lock timeout and deadlock: the statement lost to another writer, and the same request can pass later. */
    private static final Set<String> LOST_TO_A_WRITER = Set.of("55P03", "40P01");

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
