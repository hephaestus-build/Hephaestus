import {
	CheckIcon,
	CircleSlashIcon,
	CommentIcon,
	CrossReferenceIcon,
	EyeIcon,
	FileDiffIcon,
	GitBranchIcon,
	GitCommitIcon,
	GitMergeIcon,
	GitMergeQueueIcon,
	GitPullRequestClosedIcon,
	GitPullRequestDraftIcon,
	GitPullRequestIcon,
	IssueClosedIcon,
	IssueOpenedIcon,
	IssueReopenedIcon,
	IssueTracksIcon,
	LockIcon,
	MilestoneIcon,
	PencilIcon,
	PersonIcon,
	ProjectIcon,
	RepoPushIcon,
	RocketIcon,
	SkipIcon,
	TagIcon,
	UnlockIcon,
	DuplicateIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitHubAvatar, type GitHubActor } from "@/integrations/github/components/Identity";
import { Label as Badge } from "@/integrations/github/components/Label";
import { GitHubBranch } from "@/integrations/github/components/Reference";
import { RepositoryLabel, type GitHubTag } from "@/integrations/github/components/RepositoryLabel";
import { signal } from "@/integrations/github/components/states";
import { metrics } from "@/integrations/github/foundations/metrics";
import t from "./Conversation.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export const actions = {
	draft: signal("opened this pull request as a draft", GitPullRequestDraftIcon, s.gray),
	ready: signal("marked this pull request as ready for review", GitPullRequestIcon, s.green),
	converted: signal("converted this pull request to draft", GitPullRequestDraftIcon, s.gray),
	closed: signal("closed this pull request", GitPullRequestClosedIcon, s.red),
	review: signal("requested a review from", EyeIcon, s.gray),
	again: signal("requested another review from", EyeIcon, s.gray),
	remove: signal("removed the review request for", EyeIcon, s.gray),
	approved: signal("approved these changes", CheckIcon, s.green),
	changes: signal("requested changes", FileDiffIcon, s.red),
	commented: signal("commented", CommentIcon, s.gray),
	reviewed: signal("reviewed", EyeIcon, s.gray),
	dismissed: signal("dismissed a review from", CircleSlashIcon, s.gray),
	commits: signal("added", GitCommitIcon, s.gray),
	forced: signal("force-pushed the", RepoPushIcon, s.gray),
	enabled: signal("enabled auto-merge", GitMergeIcon, s.gray),
	disabled: signal("disabled auto-merge", GitMergeIcon, s.gray),
	queued: signal("added this pull request to the merge queue", GitMergeQueueIcon, s.amber),
	dequeued: signal("removed this pull request from the merge queue", GitMergeQueueIcon, s.gray),
	merged: signal("merged commit", GitMergeIcon, s.purple),
	deleted: signal("deleted the", GitBranchIcon, s.gray),
	restored: signal("restored the", GitBranchIcon, s.gray),
	deployed: signal("deployed to", RocketIcon, s.green),
	opened: signal("opened this issue", IssueOpenedIcon, s.green),
	complete: signal("closed this as completed", IssueClosedIcon, s.purple),
	declined: signal("closed this as not planned", SkipIcon, s.gray),
	duplicate: signal("closed this as a duplicate of", DuplicateIcon, s.gray),
	reopened: signal("reopened this", IssueReopenedIcon, s.green),
	locked: signal("locked this conversation", LockIcon, s.gray),
	unlocked: signal("unlocked this conversation", UnlockIcon, s.gray),
	linked: signal("mentioned this in", CrossReferenceIcon, s.gray),
	subissue: signal("added a sub-issue", IssueTracksIcon, s.gray),
	assigned: signal("assigned", PersonIcon, s.gray),
	labeled: signal("added the", TagIcon, s.gray),
	unlabeled: signal("removed the", TagIcon, s.gray),
	milestone: signal("added this to the", MilestoneIcon, s.gray),
	project: signal("added this to", ProjectIcon, s.gray),
	renamed: signal("changed the title", PencilIcon, s.gray),
};
type Detail =
	| { action: "review" | "again" | "remove" | "dismissed" | "assigned"; person: GitHubActor }
	| { action: "forced"; branch: string; before: string; after: string }
	| { action: "commits"; commits: readonly { sha: string; subject: string }[] }
	| { action: "merged"; sha: string; base: string }
	| { action: "deleted" | "restored"; branch: string }
	| { action: "labeled" | "unlabeled"; label: GitHubTag }
	| { action: "renamed"; from: string; to: string }
	| { action: "linked" | "subissue" | "duplicate"; reference: string }
	| { action: "deployed" | "milestone" | "project"; name: string }
	| {
			action:
				| "draft"
				| "ready"
				| "converted"
				| "closed"
				| "approved"
				| "changes"
				| "commented"
				| "reviewed"
				| "enabled"
				| "disabled"
				| "queued"
				| "dequeued"
				| "opened"
				| "complete"
				| "declined"
				| "reopened"
				| "locked"
				| "unlocked";
	  };
export type GitHubEventData = Detail & {
	id: string | number;
	actor: GitHubActor;
	when: string;
	body?: string;
};

function DetailText({ detail }: { detail: Detail }) {
	switch (detail.action) {
		case "assigned":
		case "review":
		case "again":
		case "remove":
		case "dismissed": {
			return (
				<>
					<GitHubAvatar actor={detail.person} size={metrics.icon} />{" "}
					<bdi className={s.at}>{detail.person.login}</bdi>
				</>
			);
		}
		case "forced": {
			return (
				<>
					<GitHubBranch name={detail.branch} /> branch from <code>{detail.before}</code> to{" "}
					<code>{detail.after}</code>
				</>
			);
		}
		case "commits": {
			return (
				<>
					{detail.commits.length} {detail.commits.length === 1 ? "commit" : "commits"}
				</>
			);
		}
		case "merged": {
			return (
				<>
					<code className={s.link}>{detail.sha}</code> into <GitHubBranch name={detail.base} />
				</>
			);
		}
		case "deleted":
		case "restored": {
			return (
				<>
					<GitHubBranch name={detail.branch} /> branch
				</>
			);
		}
		case "labeled":
		case "unlabeled": {
			return (
				<>
					<RepositoryLabel label={detail.label} /> label
				</>
			);
		}
		case "renamed": {
			return (
				<>
					<s>{detail.from}</s> <b className={s.primary}>{detail.to}</b>
				</>
			);
		}
		case "linked":
		case "subissue":
		case "duplicate": {
			return <bdi className={s.link}>{detail.reference}</bdi>;
		}
		case "deployed":
		case "milestone":
		case "project": {
			return (
				<>
					<bdi className={s.link}>{detail.name}</bdi>
					{detail.action === "milestone" && " milestone"}
				</>
			);
		}
		case "approved":
		case "changes":
		case "closed":
		case "commented":
		case "complete":
		case "converted":
		case "declined":
		case "dequeued":
		case "disabled":
		case "draft":
		case "enabled":
		case "locked":
		case "opened":
		case "queued":
		case "ready":
		case "reopened":
		case "reviewed":
		case "unlocked": {
			return null;
		}
	}
}

export function GitHubEvent({
	event,
	register = "native",
}: {
	event: GitHubEventData;
	register?: Register;
}) {
	const { actor, action, when, body } = event;
	const { icon: Icon, label, ink } = actions[action];
	const compact = register === "compact";
	return (
		<div className={cn(s.base, t.event, compact && s.compact)}>
			<span className={cn(ink, !compact && t.bullet)}>
				<Icon aria-hidden size={compact ? metrics.compact : metrics.icon} />
			</span>
			<div className={cn(s.stack, s.muted, t.sentence)}>
				<div>
					<GitHubAvatar actor={actor} size={compact ? metrics.compact : metrics.icon} />{" "}
					<bdi className={s.at}>{actor.login}</bdi>{" "}
					{actor.kind === "bot" && <Badge text="bot" tone="secondary" />} {label}{" "}
					<DetailText detail={event} /> <span>{when}</span>
				</div>
				{event.action === "commits" && (
					<div>
						{event.commits.map((c) => (
							<div key={c.sha} className={cn(s.group, t.commit)}>
								<GitCommitIcon />
								<code className={cn(s.grow, s.primary)}>{c.subject}</code>
								<code className={s.link}>{c.sha}</code>
							</div>
						))}
					</div>
				)}
				{body !== undefined && (
					<div className={cn(s.primary, !compact && s.box, !compact && s.pad)} dir="auto">
						{body}
					</div>
				)}
			</div>
		</div>
	);
}
export function GitHubTimeline({
	events,
	register = "native",
}: {
	events: readonly GitHubEventData[];
	register?: Register;
}) {
	return (
		<ol className={cn(s.base, t.timeline)} data-compact={register === "compact" || undefined}>
			{events.map((e) => (
				<li key={e.id}>
					<GitHubEvent event={e} register={register} />
				</li>
			))}
		</ol>
	);
}
