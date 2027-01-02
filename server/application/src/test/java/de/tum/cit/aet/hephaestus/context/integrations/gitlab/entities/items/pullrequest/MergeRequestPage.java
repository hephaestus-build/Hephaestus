package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** A merge request as one page of a sync names it. A test changes what it needs. */
public final class MergeRequestPage {
    private static final String VERSION = "2024-01-15T10:00:00Z";

    private final long author;
    String globalId;
    String iid;
    String title = "Add awesome feature";
    public String target = "main";

    @Nullable
    public String updatedAt = VERSION;

    @Nullable
    public String head = "a".repeat(40);

    @Nullable
    String base;

    String createdAt = VERSION;
    public String authorName = "testuser";
    boolean draft;
    boolean approved;

    @Nullable
    public List<GitLabMergeRequestProcessor.SyncReviewerData> reviewers;

    @Nullable
    String mergeStatus;

    @Nullable
    List<GitLabUserLookup> approvers;

    @Nullable
    GitLabMilestoneDTO milestone;

    GitLabHeadPipeline pipeline = GitLabHeadPipeline.NOT_CAPTURED;

    @Nullable
    List<GitLabClosingIssueClient.IssueRef> closing;

    public MergeRequestPage(long nativeId, int iid, long author) {
        this.globalId = "gid://gitlab/MergeRequest/" + nativeId;
        this.iid = Integer.toString(iid);
        this.author = author;
    }

    public GitLabMergeRequestProcessor.SyncMergeRequestData data() {
        return new GitLabMergeRequestProcessor.SyncMergeRequestData(
                globalId,
                iid,
                title,
                "This MR adds an awesome feature",
                "opened",
                draft,
                null,
                mergeStatus,
                approved,
                "https://gitlab.example.test/group/project/-/merge_requests/" + iid,
                createdAt,
                updatedAt,
                null,
                null,
                1,
                10,
                2,
                3,
                "feature/awesome-feature",
                target,
                head,
                base,
                null,
                false,
                0,
                "gid://gitlab/User/" + author,
                authorName,
                authorName,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                reviewers,
                approvers,
                null,
                milestone,
                pipeline,
                closing,
                null);
    }
}
