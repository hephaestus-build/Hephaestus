import {
	CrossReferenceIcon,
	EyeIcon,
	GitMergeIcon,
	GitPullRequestClosedIcon,
	GitPullRequestDraftIcon,
	GitPullRequestIcon,
	IssueReopenedIcon,
	PencilIcon,
	PersonIcon,
	ProjectIcon,
	RepoPushIcon,
	TagIcon,
} from "@primer/octicons-react";
import type { ContextWords } from "@/integrations/context/context";

/** What GitHub has besides the common types, and its own word where it has one. */
export const context = {
	relations: {
		child_of: { from: "Parent issue", to: "Sub-issue" },
		blocks: { from: "Blocking", to: "Blocked by" },
		planned_in: { from: "Project", to: "Item" },
		"github.milestone": { group: "planning", from: "Milestone", to: "Item" },
	},
	events: {
		ready: { label: "Marked ready for review", icon: GitPullRequestIcon },
		new_version: { label: "Pushed", icon: RepoPushIcon },
		merged: { label: "Merged", icon: GitMergeIcon },
		closed: { label: "Closed", icon: GitPullRequestClosedIcon },
		reopened: { label: "Reopened", icon: IssueReopenedIcon },
		review_requested: { label: "Review requested", icon: EyeIcon },
		"github.convert_to_draft": { label: "Converted to draft", icon: GitPullRequestDraftIcon },
		"github.head_ref_force_pushed": { label: "Force-pushed", icon: RepoPushIcon },
		"github.labeled": { label: "Label added", icon: TagIcon },
		"github.unlabeled": { label: "Label removed", icon: TagIcon },
		"github.assigned": { label: "Assigned", icon: PersonIcon },
		"github.renamed_title": { label: "Title changed", icon: PencilIcon },
		"github.cross_referenced": { label: "Mentioned", icon: CrossReferenceIcon },
		"github.added_to_project_v2": { label: "Added to project", icon: ProjectIcon },
		"github.project_v2_item_status_changed": { label: "Status changed", icon: ProjectIcon },
	},
} satisfies ContextWords;
