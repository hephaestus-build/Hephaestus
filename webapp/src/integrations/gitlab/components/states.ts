import { cn } from "cn";
import type { ReviewerState } from "@/api/types.gen";
import type { Glyph, NativeState } from "@/domain/integrations/contract/define-integration";
import {
	GitLabCheckCircleIcon,
	GitLabClockIcon,
	GitLabErrorIcon,
	GitLabCommentsIcon,
	GitLabIssueClosedIcon,
	GitLabIssueOpenIcon,
	GitLabMergeIcon,
	GitLabMergeRequestClosedIcon,
	GitLabMergeRequestDraftIcon,
	GitLabMergeRequestIcon,
} from "@/integrations/gitlab/foundations/gitlab-icons";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import tone from "./State.module.css";

export function state(label: string, glyph: Glyph, ink: string = cn(tone.neutral)): NativeState {
	return { label, icon: glyph, ink };
}
export const mergeRequest = {
	OPEN: state("Open", GitLabMergeRequestIcon, tone.success),
	DRAFT: state("Draft", GitLabMergeRequestDraftIcon, tone.warning),
	MERGED: state("Merged", GitLabMergeIcon, tone.info),
	CLOSED: state("Closed", GitLabMergeRequestClosedIcon, tone.danger),
};
export const issue = {
	OPEN: state("Open", GitLabIssueOpenIcon, tone.success),
	CLOSED: state("Closed", GitLabIssueClosedIcon, tone.info),
};
export const epic = {
	OPEN: state("Open", icon.Epic, tone.success),
	CLOSED: state("Closed", icon.EpicClosed, tone.info),
};
export const review = {
	REQUESTED: state("Awaiting review", icon.DashCircle),
	REVIEW_STARTED: state("Review started", icon.CommentDots),
	COMMENTED: state("Commented", icon.CommentLines, tone.info),
	CHANGES_REQUESTED: state("Changes requested", GitLabErrorIcon, tone.danger),
	APPROVED: state("Approved", GitLabCheckCircleIcon, tone.success),
	REVIEW_FAILED: state("Review failed", icon.Warning, tone.warning),
} satisfies Record<ReviewerState | "REVIEW_STARTED" | "REVIEW_FAILED", NativeState>;
export const discussion = {
	applied: state("Applied", GitLabCheckCircleIcon, tone.success),
	open: state("Open thread", GitLabCommentsIcon, tone.warning),
	resolved: state("Resolved", GitLabCheckCircleIcon, tone.success),
	pending: state("Pending", GitLabClockIcon, tone.warning),
};
export const kinds = {
	mergeRequest: state("Merge request", GitLabMergeRequestIcon),
	issue: state("Issue", icon.IssueTypeIssue),
	epic: state("Epic", icon.Epic),
	task: state("Task", icon.IssueTypeTask),
	incident: state("Incident", icon.IssueTypeIncident),
	ticket: state("Ticket", icon.IssueTypeTicket),
	objective: state("Objective", icon.IssueTypeObjective),
	keyResult: state("Key result", icon.IssueTypeKeyresult),
	testCase: state("Test case", icon.IssueTypeTestCase),
	requirement: state("Requirement", icon.IssueTypeRequirements),
};
