import { cn } from "cn";
import { useState } from "react";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
import { Button } from "@/integrations/gitlab/components/Button";
import { Link } from "@/integrations/gitlab/components/Link";
import { Mark } from "@/integrations/gitlab/components/Mark";
import { Search } from "@/integrations/gitlab/components/Search";
import * as shared from "@/integrations/gitlab/foundations/gitlab-icons";
import { formatNumber } from "@/lib/numbers";
import * as glyph from "./glyphs";
import css from "./Colors.module.css";
import tone from "@/integrations/gitlab/components/State.module.css";
import docs from "@/integrations/gitlab/foundations/Lifecycle/guide.module.css";

type Meaning = "success" | "danger" | "warning" | "neutral" | "info";
function entry(name: string, label: string, icon: Glyph, role: Meaning) {
	return { name, label, icon, role };
}
const icons = [
	entry("job", "CI/CD job", glyph.Job, "neutral"),
	entry("eye-slash", "Confidential issue", glyph.EyeSlash, "neutral"),
	entry("warning", "Review failed", glyph.Warning, "warning"),
	entry("approval", "Approval required", glyph.Approval, "neutral"),
	entry("approval-solid", "Approved a merge request", glyph.ApprovalSolid, "success"),
	entry("unapproval", "Withdrew approval", glyph.Unapproval, "neutral"),
	entry("assignee", "Assigned to a person", glyph.Assignee, "neutral"),
	entry("branch", "Git branch", glyph.Branch, "neutral"),
	entry("branch-deleted", "Deleted source branch", glyph.BranchDeleted, "neutral"),
	entry("calendar", "Due date", glyph.Calendar, "neutral"),
	entry("calendar-overdue", "Past due", glyph.CalendarOverdue, "danger"),
	entry("commit", "Commit SHA", glyph.Commit, "neutral"),
	entry("comment-dots", "Review started", glyph.CommentDots, "neutral"),
	entry("dash-circle", "Awaiting review", glyph.DashCircle, "neutral"),
	entry("deployments", "Deployed a revision", glyph.Deployments, "success"),
	entry("doc-code", "Changed source file", glyph.DocCode, "neutral"),
	entry("dotted-circle", "Incomplete rule", glyph.DottedCircle, "neutral"),
	entry("entity-blocked", "Blocked by another item", glyph.EntityBlocked, "danger"),
	entry("environment", "Deployment environment", glyph.Environment, "neutral"),
	entry("epic", "Open epic", glyph.Epic, "success"),
	entry("epic-closed", "Closed epic", glyph.EpicClosed, "info"),
	entry("file-modified", "Modified file", glyph.FileModified, "info"),
	entry("issue-type-issue", "Issue", glyph.IssueTypeIssue, "neutral"),
	entry("issue-type-task", "Task", glyph.IssueTypeTask, "neutral"),
	entry("issue-type-incident", "Incident", glyph.IssueTypeIncident, "neutral"),
	entry("issue-type-keyresult", "Key result", glyph.IssueTypeKeyresult, "neutral"),
	entry("issue-type-objective", "Objective", glyph.IssueTypeObjective, "neutral"),
	entry("issue-type-requirements", "Requirement", glyph.IssueTypeRequirements, "neutral"),
	entry("issue-type-test-case", "Test case", glyph.IssueTypeTestCase, "neutral"),
	entry("issue-type-ticket", "Service Desk ticket", glyph.IssueTypeTicket, "neutral"),
	entry("iteration", "Iteration", glyph.Iteration, "neutral"),
	entry("label", "Label", glyph.Label, "neutral"),
	entry("lock", "Protected branch", glyph.Lock, "neutral"),
	entry("lock-open", "Unlocked discussion", glyph.LockOpen, "neutral"),
	entry("milestone", "Milestone", glyph.Milestone, "neutral"),
	entry("pencil", "Draft or edit", glyph.Pencil, "neutral"),
	entry("pipeline", "CI/CD pipeline", glyph.Pipeline, "neutral"),
	entry("project", "Project", glyph.Project, "neutral"),
	entry("question-o", "Unknown state", glyph.QuestionO, "neutral"),
	entry("quick-actions", "Quick action", glyph.QuickActions, "neutral"),
	entry("retry", "Run again", glyph.Retry, "info"),
	entry("rocket-launch", "Automatic merge", glyph.RocketLaunch, "info"),
	entry("snippet", "Snippet", glyph.Snippet, "neutral"),
	entry("status-alert", "Override or warning", glyph.StatusAlert, "warning"),
	entry("status-cancelled", "Canceled", glyph.StatusCancelled, "neutral"),
	entry("status-failed", "Merge blocked", glyph.StatusFailed, "danger"),
	entry("status-health", "Coverage or check", glyph.StatusHealth, "neutral"),
	entry("status-paused", "Paused", glyph.StatusPaused, "warning"),
	entry("status-running", "Check in progress", glyph.StatusRunning, "info"),
	entry("status-scheduled", "Scheduled job", glyph.StatusScheduled, "info"),
	entry("status-stopped", "Stopped environment", glyph.StatusStopped, "neutral"),
	entry("status-success", "Successful job", glyph.StatusSuccess, "success"),
	entry("status-waiting", "Waiting for a resource", glyph.StatusWaiting, "warning"),
	entry(
		"status_canceled_borderless",
		"Canceled job on a status disk",
		glyph.StatusCanceledBorderless,
		"neutral",
	),
	entry(
		"status_created_borderless",
		"Created job on a status disk",
		glyph.StatusCreatedBorderless,
		"neutral",
	),
	entry(
		"status_failed_borderless",
		"Failed job on a status disk",
		glyph.StatusFailedBorderless,
		"danger",
	),
	entry(
		"status_manual_borderless",
		"Manual job on a status disk",
		glyph.StatusManualBorderless,
		"neutral",
	),
	entry(
		"status_pending_borderless",
		"Pending job on a status disk",
		glyph.StatusPendingBorderless,
		"warning",
	),
	entry(
		"status_preparing_borderless",
		"Preparing job on a status disk",
		glyph.StatusPreparingBorderless,
		"neutral",
	),
	entry(
		"status_running_borderless",
		"Running job on a status disk",
		glyph.StatusRunningBorderless,
		"info",
	),
	entry(
		"status_scheduled_borderless",
		"Scheduled job on a status disk",
		glyph.StatusScheduledBorderless,
		"neutral",
	),
	entry(
		"status_skipped_borderless",
		"Skipped job on a status disk",
		glyph.StatusSkippedBorderless,
		"neutral",
	),
	entry(
		"status_success_borderless",
		"Passed job on a status disk",
		glyph.StatusSuccessBorderless,
		"success",
	),
	entry(
		"status_warning_borderless",
		"Warning job on a status disk",
		glyph.StatusWarningBorderless,
		"warning",
	),
	entry("status_created", "Stage created", glyph.StatusCreatedOutline, "neutral"),
	entry("status_manual", "Manual job", glyph.StatusManualOutline, "neutral"),
	entry("status_preparing", "Preparing a runner", glyph.StatusPreparingOutline, "info"),
	entry("status_skipped", "Skipped job", glyph.StatusSkippedOutline, "neutral"),
	entry("status_pending", "Pending stage", glyph.StatusPendingOutline, "warning"),
	entry("status_running", "Running stage", glyph.StatusRunningOutline, "info"),
	entry("status_warning", "Passed with warnings", glyph.StatusWarningOutline, "warning"),
	entry("status_canceled", "Canceled stage", glyph.StatusCanceledOutline, "neutral"),
	entry("status_success", "Passed stage", glyph.StatusSuccessOutline, "success"),
	entry("status_scheduled", "Scheduled stage", glyph.StatusScheduledOutline, "info"),
	entry("tag", "Git tag", glyph.Tag, "neutral"),
	entry("tanuki", "Project bot", glyph.Tanuki, "neutral"),
	entry("thumb-up", "Thumbs up", glyph.ThumbUp, "neutral"),
	entry("thumb-down", "Thumbs down", glyph.ThumbDown, "neutral"),
	entry("todo-add", "To-do item", glyph.TodoAdd, "info"),
	entry("todo-done", "Completed to-do item", glyph.TodoDone, "success"),
	entry("user", "User", glyph.User, "neutral"),
	entry("weight", "Issue weight", glyph.Weight, "neutral"),
	entry("time-out", "Timeout", glyph.TimeOut, "neutral"),
	entry("comment-lines", "Reviewer commented", glyph.CommentLines, "info"),
	entry("information-o", "Information", glyph.Information, "info"),
	entry("file-addition", "Added file", glyph.FileAddition, "success"),
	entry("file-deletion", "Deleted file", glyph.FileDeletion, "danger"),
	entry("history", "Revision history", glyph.History, "neutral"),
	entry("link", "Linked work items", glyph.Related, "neutral"),
	entry("folder", "Directory", glyph.Folder, "neutral"),
	entry("task-done", "Completed task", glyph.TaskDone, "success"),
	entry("list-task", "Tasks in a description", glyph.TaskList, "neutral"),
	entry("release", "Release", glyph.Release, "neutral"),
	entry("repository", "Repository", glyph.Repository, "neutral"),
	entry("pipeline-schedule", "Pipeline schedule", glyph.Schedule, "neutral"),
	entry("chart", "Unit test report", glyph.Tests, "neutral"),
	entry("package", "Package", glyph.Package, "neutral"),
	entry("merge-request", "Open merge request", shared.GitLabMergeRequestIcon, "success"),
	entry(
		"merge-request-close",
		"Closed merge request",
		shared.GitLabMergeRequestClosedIcon,
		"danger",
	),
	entry("merge", "Merged merge request", shared.GitLabMergeIcon, "info"),
	entry("issue-open-m", "Open issue", shared.GitLabIssueOpenIcon, "success"),
	entry("issue-close", "Closed issue", shared.GitLabIssueClosedIcon, "info"),
	entry("check-circle", "Approved", shared.GitLabCheckCircleIcon, "success"),
	entry("error", "Changes requested", shared.GitLabErrorIcon, "danger"),
	entry("comment", "Comment", shared.GitLabCommentIcon, "neutral"),
	entry("comments", "Comments", shared.GitLabCommentsIcon, "neutral"),
	entry("code", "Code", shared.GitLabCodeIcon, "neutral"),
	entry("eye", "Review", shared.GitLabEyeIcon, "neutral"),
	entry("review-list", "Review requested", shared.GitLabReviewListIcon, "neutral"),
	entry("review-warning", "Returned for changes", shared.GitLabReviewWarningIcon, "warning"),
	entry("review-checkmark", "Approved review", shared.GitLabReviewCheckmarkIcon, "success"),
	entry("hourglass", "Waiting", shared.GitLabHourglassIcon, "warning"),
	entry("users", "Users", shared.GitLabUsersIcon, "neutral"),
	entry("clock", "Clock", shared.GitLabClockIcon, "neutral"),
	entry("check", "Done", shared.GitLabCheckIcon, "success"),
	entry("group", "Group", shared.GitLabGroupIcon, "neutral"),
	entry("status_failed", "Failed pipeline", shared.GitLabStatusFailedIcon, "danger"),
	entry("gitlab_logo", "GitLab mark", Mark, "neutral"),
].sort((a, b) => a.name.localeCompare(b.name));

export function Icons() {
	const [query, setQuery] = useState("");
	const [size, setSize] = useState<12 | 16 | 24>(16);
	const matches = icons.filter(({ name, label, role }) =>
		`${name} ${label} ${role}`.toLowerCase().includes(query.trim().toLowerCase()),
	);
	return (
		<div className={cn(css.base, docs.guide)}>
			<div className={docs.block}>
				<div className={docs.heading}>
					<h2>Find an icon</h2>
					<Link href="https://www.npmjs.com/package/@gitlab/svgs/v/3.170.0">
						@gitlab/svgs 3.170.0
					</Link>
				</div>
				<p>
					Each pair shows the same glyph on a light and a dark surface. The label describes its use
					in this library. A draft uses the merge request glyph with a warning color.
				</p>
				<div className={docs.search}>
					<Search
						label="Find an icon by name, meaning or color role"
						value={query}
						onChange={setQuery}
					/>
					<div className={css.row}>
						{([12, 16, 24] as const).map((value) => (
							<Button
								key={value}
								onClick={() => setSize(value)}
								variant={value === size ? "confirm" : "default"}
							>
								{value} px
							</Button>
						))}
					</div>
				</div>
				<output>
					{formatNumber(matches.length)} of {formatNumber(icons.length)} icons at {size} px
				</output>
			</div>
			{matches.length === 0 ? (
				<p>No matching icons. Try “approval” or “warning”.</p>
			) : (
				<ul className={docs.iconGrid}>
					{matches.map(({ name, label, role, icon: Icon }) => (
						<li className={docs.item} key={name}>
							<div className={docs.glyphPair} aria-hidden>
								{["light", "dark"].map((theme) => (
									<div key={theme} className={theme}>
										<div className={cn(css.base, docs.glyphs)}>
											<Icon size={size} className={tone[role]} />
										</div>
									</div>
								))}
							</div>
							<div className={docs.caption}>
								<code className={css.code}>{name}</code>
								<span>{label}</span>
								<span className={css.subtle}>
									{name === "gitlab_logo" ? "Original colors" : role}
								</span>
							</div>
						</li>
					))}
				</ul>
			)}
		</div>
	);
}
