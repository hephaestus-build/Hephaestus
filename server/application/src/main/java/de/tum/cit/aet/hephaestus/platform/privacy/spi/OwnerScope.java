package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Collection;
import org.jspecify.annotations.Nullable;

/** Binds the workspace and account independently. Board and person operations have exclusive scopes. */
public interface OwnerScope {
    /** Marks a job with a stored owner or authorized maintenance that resolves the owner it operates on. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface StoredOwnerOperation {}

    long fromPrincipal(PersonAct act);

    /** The owner comes from the stored job or an admitted maintenance operation. */
    void ofJob(long account);

    /** Binds only the workspace of an admitted operation. A board requires its own transaction. */
    void ofWorkspaceJob(long workspace);

    /**
     * Binds the workspace, or keeps the binding of a transaction that already carries it. The narrower binding of a
     * board stays: the step never switches the owner.
     */
    void keepWorkspaceJob(long workspace);

    /**
     * Runs one step of a maintenance transaction that spans workspaces, such as the removal of an item that two of them
     * import. The step keeps the locks and the rollback of its transaction: a second transaction would wait for them.
     * Write the pending changes of the entities before the step and at its end, because each write needs its own owner.
     * An account or a board never changes its workspace.
     */
    void inWorkspaceJob(long workspace, Runnable step);

    /**
     * The owner is a board of a workspace, from the stored job or an admitted maintenance operation. A board worker
     * never binds an account, so the board's rows open and no person's rows do.
     */
    void ofBoardJob(long workspace, long board);

    /**
     * The owner is a person: the account, if there is one, and the Slack users among these identities, whose rows it may
     * read and delete in every workspace. An identity of another tool that has a team matches no such row, because the
     * table refuses an ID of its form. The last call decides about the Slack users, also with none.
     */
    void ofPerson(@Nullable Long account, Collection<PersonIdentity> identities);
}
