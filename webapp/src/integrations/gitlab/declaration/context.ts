import type { ContextWords } from "@/domain/items/context/context";
import {
	GitLabCheckCircleIcon,
	GitLabCommentIcon,
	GitLabCommentsIcon,
	GitLabMergeIcon,
	GitLabMergeRequestClosedIcon,
	GitLabMergeRequestIcon,
	GitLabReviewCheckmarkIcon,
	GitLabReviewListIcon,
} from "@/integrations/gitlab/foundations/gitlab-icons";
import {
	ApprovalSolid,
	Commit,
	Iteration,
	Label,
	Milestone,
	Unapproval,
	Weight,
} from "@/integrations/gitlab/foundations/glyphs";

/** What GitLab has besides the common types, and its own word where it has one. */
export const context = {
	relations: {
		child_of: { from: "Parent", to: "Child item" },
		blocks: { from: "Blocks", to: "Is blocked by" },
		related_to: { from: "Relates to", to: "Relates to" },
		"gitlab.milestone": { group: "planning", from: "Milestone", to: "Item" },
		"gitlab.iteration": { group: "planning", from: "Iteration", to: "Item" },
	},
	events: {
		ready: { label: "Marked as ready", icon: GitLabMergeRequestIcon },
		new_version: { label: "Added commits", icon: Commit },
		merged: { label: "Merged", icon: GitLabMergeIcon },
		closed: { label: "Closed", icon: GitLabMergeRequestClosedIcon },
		review_requested: { label: "Requested review", icon: GitLabReviewListIcon },
		review_submitted: { label: "Reviewed", icon: GitLabReviewCheckmarkIcon },
		approval_withdrawn: { label: "Unapproved", icon: Unapproval },
		comment_added: { label: "Commented", icon: GitLabCommentIcon },
		thread_resolved: { label: "Resolved thread", icon: GitLabCheckCircleIcon },
		thread_reopened: { label: "Reopened thread", icon: GitLabCommentsIcon },
		"gitlab.approved": { label: "Approved", icon: ApprovalSolid },
		"gitlab.label_added": { label: "Label added", icon: Label },
		"gitlab.label_removed": { label: "Label removed", icon: Label },
		"gitlab.milestone_changed": { label: "Milestone changed", icon: Milestone },
		"gitlab.iteration_changed": { label: "Iteration changed", icon: Iteration },
		"gitlab.weight_changed": { label: "Weight changed", icon: Weight },
	},
} satisfies ContextWords;
