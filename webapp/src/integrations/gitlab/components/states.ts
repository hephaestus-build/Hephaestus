import { cn } from "cn";
import type { ReviewerState } from "@/api/types.gen";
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
} from "@/components/icons/gitlab-icons";
import type { Glyph, NativeState } from "@/integrations/define-integration";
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
export const health = {
	onTrack: state("On track", icon.StatusSuccess, tone.success),
	attention: state("Needs attention", icon.StatusAlert, tone.warning),
	atRisk: state("At risk", icon.StatusFailed, tone.danger),
};
export const workflow = {
	triage: state("Triage", icon.DottedCircle),
	todo: state("To do", icon.StatusWaiting),
	active: state("In progress", icon.StatusRunning, tone.info),
	done: state("Done", icon.StatusSuccess, tone.success),
	canceled: state("Won’t do", icon.StatusCancelled, tone.danger),
	duplicate: state("Duplicate", icon.StatusCancelled, tone.danger),
};
export const todo = {
	pending: state("To Do", icon.TodoAdd, tone.info),
	snoozed: state("Snoozed", GitLabClockIcon, tone.brand),
	done: state("Done", icon.TodoDone, tone.success),
};
export const mergeChecks = {
	checking: state("Checking if merge request can be merged", icon.StatusRunning, tone.info),
	conflict: state("Merge conflicts", icon.EntityBlocked, tone.danger),
	rebase: state("Rebase required", icon.Retry, tone.warning),
	blocked: state("Merge blocked", icon.StatusFailed, tone.danger),
	bypassed: state("Merge with caution", icon.StatusAlert, tone.warning),
	ready: state("Ready to merge!", GitLabCheckCircleIcon, tone.success),
	auto: state("Auto-merge enabled", icon.RocketLaunch, tone.info),
	train: state("On the merge train", icon.Pipeline, tone.info),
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
