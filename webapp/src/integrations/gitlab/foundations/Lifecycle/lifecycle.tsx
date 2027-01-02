import type {
	Availability,
	Board,
	Comparison,
	NativeState,
	Piece,
	Transition,
} from "@/domain/integrations/contract/define-integration";
import { Badge } from "@/integrations/gitlab/components/Badge";
import {
	health,
	mergeChecks,
	todo,
	workflow,
} from "@/integrations/gitlab/components/library-states";
import {
	issue,
	mergeRequest,
	discussion,
	epic,
	review,
} from "@/integrations/gitlab/components/states";
import { ci, headChecks } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import { environments } from "@/integrations/gitlab/items/repository/Project";
import {
	available,
	needed,
	changeFacts,
	issueFacts,
	reviewFacts,
	discussionFacts,
	mergeFacts,
	jobFacts,
	planFacts,
	piece,
	sources as s,
	type Id,
} from "./catalog";

function badge(
	id: Id,
	subject: string,
	value: NativeState,
	source: string,
	availability: Availability,
	compare?: Comparison,
) {
	return piece(
		"lifecycle",
		id,
		`${subject} · ${value.label}`,
		source,
		availability,
		(register) => (
			<Badge
				value={value}
				register={register}
				textOnly={value === mergeRequest.DRAFT || subject === "Issue"}
			/>
		),
		{ compare },
	);
}
const auto = needed("Auto-merge setting and actor");
const environment = needed("Environment name and state");
const progress = needed("Work item status and category");
const risk = needed("Issue health status");
const todos = needed("To-do state and snooze time");
const check = available("WorkItem.checks");
export const lifecycle = [
	badge("GL-40", "Merge request", mergeRequest.DRAFT, s.statusBadge, changeFacts),
	badge("GL-41", "Merge request", mergeRequest.OPEN, s.mr, changeFacts),
	badge("GL-42", "Merge request", mergeRequest.MERGED, s.mr, changeFacts, "done"),
	badge("GL-43", "Merge request", mergeRequest.CLOSED, s.mr, changeFacts),
	badge("GL-44", "Merge checks", mergeChecks.checking, s.check, mergeFacts),
	badge("GL-45", "Merge checks", mergeChecks.conflict, s.conflicts, mergeFacts),
	badge("GL-46", "Merge checks", mergeChecks.rebase, s.check, mergeFacts),
	badge("GL-47", "Merge checks", mergeChecks.blocked, s.merge, mergeFacts),
	badge("GL-48", "Merge checks", mergeChecks.ready, s.merge, mergeFacts),
	badge("GL-49", "Merge request", mergeChecks.auto, s.auto, auto),
	badge("GL-50", "Merge request", mergeChecks.train, s.train, needed("Merge train and position")),
	badge(
		"GL-97",
		"Reviewer",
		review.REVIEW_STARTED,
		s.reviewerSource,
		needed("Reviewer interaction state"),
	),
	badge(
		"GL-98",
		"Reviewer",
		review.REVIEW_FAILED,
		s.reviewerSource,
		needed("Reviewer interaction state"),
	),
	badge("GL-99", "Merge checks", mergeChecks.bypassed, s.review, mergeFacts),
	badge("GL-51", "Reviewer", review.REQUESTED, s.review, reviewFacts, "waiting"),
	badge("GL-52", "Reviewer", review.COMMENTED, s.review, reviewFacts),
	badge("GL-53", "Reviewer", review.CHANGES_REQUESTED, s.review, reviewFacts),
	badge("GL-54", "Reviewer", review.APPROVED, s.approvals, reviewFacts),
	badge(
		"GL-55",
		"Review comment",
		discussion.pending,
		s.review,
		needed("Unpublished review comments"),
	),
	badge("GL-56", "Discussion", discussion.open, s.discussion, discussionFacts),
	badge("GL-57", "Discussion", discussion.resolved, s.discussion, discussionFacts),
	badge(
		"GL-58",
		"Pipeline",
		ci.blocked,
		s.manual,
		needed("Blocking manual job and pipeline status"),
	),
	badge(
		"GL-59",
		"Pipeline",
		ci.warnings,
		s.job,
		needed("Pipeline detailed status and allowed failures"),
	),
	badge("GL-60", "Job", ci.created, s.job, jobFacts),
	badge("GL-61", "Job", ci.waiting_for_resource, s.job, jobFacts),
	badge("GL-62", "Job", ci.pending, s.job, jobFacts),
	badge("GL-63", "Job", ci.preparing, s.job, jobFacts),
	badge("GL-64", "Job", ci.running, s.job, jobFacts),
	badge("GL-65", "Job", ci.failed, s.job, jobFacts),
	badge("GL-66", "Job", ci.success, s.job, jobFacts),
	badge("GL-67", "Job", ci.canceling, s.job, jobFacts),
	badge("GL-68", "Job", ci.canceled, s.job, jobFacts),
	badge("GL-69", "Job", ci.skipped, s.job, jobFacts),
	badge("GL-70", "Job", ci.manual, s.manual, jobFacts),
	badge("GL-71", "Job", ci.scheduled, s.manual, jobFacts),
	badge("GL-72", "Job", ci.warning, s.job, needed("Failed job and allow_failure")),
	badge("GL-73", "Job", ci.waiting_for_callback, s.job, jobFacts),
	badge("GL-74", "Head pipeline", headChecks.SUCCESS, s.pipeline, check),
	badge("GL-75", "Head pipeline", headChecks.FAILURE, s.pipeline, check),
	badge("GL-76", "Head pipeline", headChecks.SKIPPED, s.pipeline, check),
	badge("GL-77", "Head pipeline", headChecks.NO_PIPELINE, s.pipeline, check),
	badge("GL-78", "Issue", issue.OPEN, s.issue, issueFacts),
	badge("GL-79", "Issue", issue.CLOSED, s.issue, issueFacts),
	badge("GL-80", "Epic", epic.OPEN, s.epic, planFacts),
	badge("GL-81", "Epic", epic.CLOSED, s.epic, planFacts),
	badge("GL-82", "Status category", workflow.triage, s.workflow, progress),
	badge("GL-83", "Status", workflow.todo, s.workflow, progress),
	badge("GL-84", "Status", workflow.active, s.workflow, progress),
	badge("GL-85", "Status", workflow.done, s.workflow, progress),
	badge("GL-86", "Status", workflow.canceled, s.workflow, progress),
	badge("GL-96", "Status", workflow.duplicate, s.workflow, progress),
	badge("GL-87", "Health status", health.onTrack, s.health, risk),
	badge("GL-88", "Health status", health.attention, s.health, risk),
	badge("GL-89", "Health status", health.atRisk, s.health, risk),
	badge("GL-90", "To-Do List", todo.pending, s.todo, todos),
	badge("GL-91", "To-Do List", todo.snoozed, s.todo, todos),
	badge("GL-92", "To-Do List", todo.done, s.todo, todos),
	badge("GL-93", "Environment", environments.available, s.environment, environment),
	badge("GL-94", "Environment", environments.stopping, s.environment, environment),
	badge("GL-95", "Environment", environments.stopped, s.environment, environment),
] satisfies Piece[];

function edge(from: Id, to: Id, cause: string): Transition {
	return { from, to, cause };
}
export const flows = [
	{
		label: "Merge request !42",
		transitions: [
			edge("GL-40", "GL-41", "Nia marks the draft as ready."),
			edge("GL-41", "GL-40", "Nia marks it as a draft again."),
			edge("GL-41", "GL-43", "Nia closes the request without merging."),
			edge("GL-43", "GL-41", "Nia reopens the request."),
			edge("GL-41", "GL-42", "Remy merges after all required checks pass."),
		],
	},
	{
		label: "Merge checks and merge trains",
		transitions: [
			edge("GL-44", "GL-45", "GitLab detects a conflict with main."),
			edge("GL-45", "GL-44", "Nia resolves the conflict and pushes."),
			edge("GL-44", "GL-46", "GitLab requires a fast-forward merge and main has advanced."),
			edge("GL-46", "GL-44", "Nia rebases onto main."),
			edge("GL-44", "GL-47", "GitLab finds an unresolved thread."),
			edge("GL-47", "GL-48", "Nia applies the suggestion and all other checks pass."),
			edge("GL-47", "GL-99", "Remy bypasses a change request after discussion."),
			edge("GL-99", "GL-47", "Remy removes the override."),
			edge("GL-47", "GL-49", "Remy sets auto-merge while checks run."),
			edge("GL-49", "GL-47", "Remy cancels auto-merge before checks pass."),
			edge("GL-49", "GL-50", "GitLab adds the request to the train when checks pass."),
			edge("GL-50", "GL-42", "GitLab merges the first request after its train pipeline passes."),
			edge("GL-50", "GL-47", "GitLab removes the request when its train pipeline fails."),
		],
	},
	{
		label: "Reviewer",
		transitions: [
			edge("GL-51", "GL-97", "Remy starts a review."),
			edge("GL-51", "GL-98", "The review bot fails to finish its review."),
			edge("GL-98", "GL-51", "Nia requests another review."),
			edge("GL-97", "GL-52", "Remy submits a comment without approval."),
			edge("GL-52", "GL-53", "Remy requests changes to the tokenizer."),
			edge("GL-53", "GL-51", "Nia requests another review after a push."),
			edge("GL-51", "GL-54", "Remy approves the fix."),
			edge(
				"GL-54",
				"GL-51",
				"Nia changes an owned file and requests review after GitLab resets approval.",
			),
		],
	},
	{
		label: "Line discussion",
		transitions: [
			edge("GL-55", "GL-56", "Remy submits the pending review."),
			edge("GL-56", "GL-57", "Nia applies the suggestion and GitLab resolves the thread."),
			edge("GL-57", "GL-56", "Remy reopens the thread for another case."),
		],
	},
	{
		label: "Job, runner and retry",
		transitions: [
			edge("GL-60", "GL-62", "GitLab queues the job when its dependencies pass."),
			edge("GL-62", "GL-63", "A runner picks up the job."),
			edge("GL-63", "GL-64", "The runner starts the script."),
			edge("GL-64", "GL-65", "The test exits with status 1."),
			edge("GL-65", "GL-62", "Nia retries the job and GitLab queues a new attempt."),
			edge("GL-64", "GL-66", "The runner reports a successful exit."),
			edge("GL-64", "GL-67", "Nia cancels the job during the script."),
			edge("GL-67", "GL-68", "The runner finishes after_script."),
			edge("GL-64", "GL-73", "The job waits for an external service."),
			edge("GL-73", "GL-66", "The service reports success."),
		],
	},
	{
		label: "Job conditions",
		transitions: [
			edge("GL-60", "GL-69", "GitLab skips deploy after a required test fails."),
			edge("GL-60", "GL-61", "Another deployment holds the resource group."),
			edge("GL-61", "GL-62", "GitLab releases the resource for this deployment."),
			edge("GL-60", "GL-71", "GitLab schedules a delayed job."),
			edge("GL-71", "GL-62", "GitLab queues the job when its delay ends."),
			edge("GL-60", "GL-70", "GitLab waits for someone to run a manual job."),
			edge("GL-70", "GL-62", "Remy runs the manual job."),
			edge("GL-64", "GL-72", "The lint script fails with allow_failure enabled."),
		],
	},
	{
		label: "Head pipeline",
		transitions: [
			edge("GL-77", "GL-75", "Nia pushes and the new pipeline fails."),
			edge("GL-75", "GL-74", "Nia pushes a fix and the next pipeline passes."),
			edge("GL-74", "GL-76", "Nia skips CI on the next push."),
			edge("GL-58", "GL-64", "Remy starts the manual production job."),
			edge("GL-64", "GL-74", "The production job passes and completes the pipeline."),
			edge("GL-59", "GL-74", "Nia retries the allowed failure and it passes."),
		],
	},
	{
		label: "Issue and epic",
		transitions: [
			edge("GL-78", "GL-79", "Remy merges !42 with a closing reference to #87."),
			edge("GL-79", "GL-78", "Sol reopens #87 after a regression."),
			edge("GL-80", "GL-81", "Remy closes &5 after checking the child items."),
			edge("GL-81", "GL-80", "Remy reopens &5 for a follow-up."),
		],
	},
	{
		label: "Work item status",
		transitions: [
			edge("GL-82", "GL-83", "Sol accepts the issue for the next iteration."),
			edge("GL-83", "GL-84", "Nia starts work on #87."),
			edge("GL-84", "GL-85", "Nia sets Done and GitLab closes #87."),
			edge("GL-83", "GL-86", "Sol chooses Won’t do and GitLab closes the item."),
			edge("GL-83", "GL-96", "Sol closes a duplicate after linking it to #87."),
			edge("GL-86", "GL-83", "Sol moves the item back to To do and GitLab reopens it."),
		],
	},
	{
		label: "Health status",
		transitions: [
			edge("GL-87", "GL-88", "Nia flags a risk to the due date."),
			edge("GL-88", "GL-89", "Nia reports that the deployment is blocked."),
			edge("GL-89", "GL-87", "Nia updates the status after the deployment succeeds."),
		],
	},
	{
		label: "To-Do List",
		transitions: [
			edge("GL-90", "GL-91", "Remy snoozes the review until tomorrow."),
			edge("GL-91", "GL-90", "GitLab returns it when the snooze ends."),
			edge("GL-90", "GL-92", "Remy marks the to-do item as done."),
			edge("GL-92", "GL-90", "Remy adds it back from Done."),
		],
	},
	{
		label: "Review app",
		transitions: [
			edge("GL-93", "GL-94", "GitLab starts the stop job when Nia deletes the branch."),
			edge("GL-94", "GL-95", "The runner finishes the stop job."),
			edge("GL-95", "GL-93", "Nia runs a new deployment to this environment."),
		],
	},
] satisfies Board["flows"];
