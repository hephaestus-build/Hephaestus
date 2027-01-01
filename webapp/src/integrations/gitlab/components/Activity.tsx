import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import {
	GitLabCommentsIcon,
	GitLabCheckCircleIcon,
	GitLabMergeIcon,
	GitLabMergeRequestIcon,
	GitLabMergeRequestClosedIcon,
	GitLabIssueOpenIcon,
	GitLabIssueClosedIcon,
	GitLabReviewListIcon,
	GitLabReviewWarningIcon,
} from "@/integrations/gitlab/foundations/gitlab-icons";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { GitLabThread, type Thread } from "@/integrations/gitlab/items/pull-request/Review";
import type { Actor } from "./Identity";
import { Label as IssueLabel, type LabelInfo } from "./Label";
import { GitLabNote, type Note } from "./Note";
import { GitLabReference, type Reference } from "./Reference";
import { state } from "./states";
import { Timestamp } from "./Timestamp";
import tone from "./State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export const actions = {
	opened: state("opened merge request", GitLabMergeRequestIcon, tone.success),
	closed: state("closed", GitLabMergeRequestClosedIcon, tone.danger),
	reopened: state("reopened", GitLabMergeRequestIcon, tone.success),
	draft: state("marked this merge request as draft", icon.Pencil),
	ready: state("marked this merge request as ready", GitLabMergeRequestIcon, tone.success),
	requested: state("requested review from", GitLabReviewListIcon, tone.info),
	assigned: state("assigned to", icon.Assignee),
	label: state("added", icon.Label),
	comment: state("started a thread on", GitLabCommentsIcon, tone.info),
	changes: state("requested changes", GitLabReviewWarningIcon, tone.warning),
	pushed: state("added 1 commit", icon.Commit),
	applied: state("applied a suggestion in", icon.FileModified, tone.info),
	resolved: state("resolved the thread", GitLabCheckCircleIcon, tone.success),
	unresolved: state("unresolved a thread", GitLabCommentsIcon, tone.warning),
	again: state("requested a new review from", icon.Retry, tone.info),
	approved: state("approved this merge request", icon.ApprovalSolid, tone.success),
	revoked: state("unapproved this merge request", icon.Unapproval),
	auto: state("enabled an automatic merge when all merge checks for", icon.RocketLaunch, tone.info),
	cancel: state("canceled the automatic merge", icon.StatusCancelled),
	merged: state("merged", GitLabMergeIcon, tone.info),
	deleted: state("deleted the source branch", icon.BranchDeleted),
	issueOpened: state("opened issue", GitLabIssueOpenIcon, tone.success),
	issueClosed: state("closed via merge request", GitLabIssueClosedIcon, tone.info),
	locked: state("locked the discussion", icon.Lock),
	unlocked: state("unlocked the discussion", icon.LockOpen),
	startedJob: state("started the manual job", icon.StatusRunningOutline, tone.info),
	passedJob: state("completed the job", icon.StatusSuccessOutline, tone.success),
	deployed: state("deployed to", icon.Deployments, tone.success),
};
export interface Activity {
	actor: Actor;
	age: string;
	action: keyof typeof actions;
	target?: Reference;
	label?: LabelInfo;
	message?: string;
	job?: { name: string; pipeline: number };
	note?: Note;
	thread?: Thread;
}

export function GitLabActivity({ event, register }: { event: Activity; register: Register }) {
	const { actor, action, age, target, label, message, note, thread } = event;
	const descriptor = actions[action];
	const Icon = descriptor.icon;
	const significant = [
		"opened",
		"comment",
		"approved",
		"changes",
		"closed",
		"merged",
		"issueClosed",
		"issueOpened",
		"reopened",
		"resolved",
		"deployed",
		"passedJob",
		"startedJob",
	].includes(action);
	return (
		<div className={cn(css.base, css.activity, register === "compact" && css.dense)}>
			<span className={cn(css.eventIcon, !significant && css.eventDot)}>
				{significant && <Icon size={glSize.icon} className={descriptor.ink} />}
			</span>
			<div className={cn(css.grow, css.stack)}>
				<div className={css.eventText}>
					<bdi className={css.strong}>{actor.name}</bdi> {descriptor.label}
					{target && (
						<>
							{" "}
							<GitLabReference value={target} register={register} />
						</>
					)}
					{action === "auto" && " pass"}
					{label && (
						<>
							{" "}
							<IssueLabel label={label} register={register} /> label
						</>
					)}
					{event.job && (
						<>
							{" "}
							<bdi className={css.code}>{event.job.name}</bdi> in pipeline{" "}
							<bdi className={css.link}>#{event.job.pipeline}</bdi>
						</>
					)}{" "}
					<Timestamp age={age} />
				</div>
				{message !== undefined && <div className={css.prose}>{message}</div>}
				{note && <GitLabNote note={note} register={register} />}
				{thread && <GitLabThread thread={thread} register={register} />}
			</div>
		</div>
	);
}

export function GitLabTimeline({
	events,
	register,
}: {
	events: readonly Activity[];
	register: Register;
}) {
	return (
		<ol className={cn(css.base, css.timeline)} aria-label="Activity">
			{events.map((event, i) => (
				<li key={i}>
					<GitLabActivity event={event} register={register} />
				</li>
			))}
		</ol>
	);
}
