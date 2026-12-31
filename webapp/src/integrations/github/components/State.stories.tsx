import { cn } from "cn";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { State } from "./State";
import {
	conversation,
	decisions,
	deployments,
	discussion,
	issueReasons,
	issues,
	merge,
	milestones,
	pulls,
	queue,
	releases,
	rollup,
	signature,
	unseen,
} from "./states";
import s from "@/integrations/github/foundations/Primer.module.css";

const pullRequestStates = (r: Register) => (
	<div className={cn(s.base, s.group)}>
		{[pulls.OPEN, pulls.DRAFT, pulls.CLOSED, pulls.MERGED].map((state) => (
			<State key={state.label} state={state} register={r} />
		))}
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Pair each state with its work kind and icon. */
export const Default = meta.story({ render: () => pullRequestStates("native") });
export const Small = meta.story({
	render: () => (
		<div className={cn(s.base, s.group)}>
			{[issues.OPEN, issues.CLOSED, pulls.OPEN, pulls.DRAFT, pulls.CLOSED, pulls.MERGED].map(
				(state, i) => (
					<State state={state} key={i} size="small" />
				),
			)}
		</div>
	),
});
export const PullRequest = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={pulls.DRAFT} />
			<State state={pulls.OPEN} />
			<State state={pulls.CLOSED} />
			<State state={pulls.MERGED} />
			<State state={merge.READY} />
		</div>
	),
});
export const Issue = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={issues.OPEN} />
			<State state={issues.CLOSED} />
			<State state={issueReasons.COMPLETED} />
			<State state={issueReasons.NOT_PLANNED} />
			<State state={issueReasons.DUPLICATE} />
			<State state={issueReasons.REOPENED} />
		</div>
	),
});
export const Conversation = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={conversation.LOCKED} />
			<State state={conversation.UNLOCKED} />
			<State state={conversation.EDITED} />
			<State state={conversation.DELETED} />
		</div>
	),
});
export const Unknown = meta.story({ render: () => <State state={unseen} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => pullRequestStates("compact"),
});
export const DiscussionStates = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={discussion.OPEN} />
			<State state={discussion.UNANSWERED} />
			<State state={discussion.ANSWERED} />
			<State state={discussion.RESOLVED} />
			<State state={discussion.OUTDATED} />
			<State state={discussion.DUPLICATE} />
		</div>
	),
});
export const MilestoneStates = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={milestones.OPEN} />
			<State state={milestones.CLOSED} />
		</div>
	),
});
export const QueueStates = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={queue.QUEUED} />
			<State state={queue.AWAITING_CHECKS} />
			<State state={queue.MERGEABLE} />
			<State state={queue.UNMERGEABLE} />
			<State state={queue.LOCKED} />
			<State state={merge.REMOVED} />
		</div>
	),
});
export const ReleaseStates = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={releases.DRAFT} />
			<State state={releases.PRERELEASE} />
			<State state={releases.PUBLISHED} />
			<State state={releases.LATEST} />
		</div>
	),
});
export const DeploymentStates = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={deployments.QUEUED} />
			<State state={deployments.PENDING} />
			<State state={deployments.WAITING} />
			<State state={deployments.IN_PROGRESS} />
			<State state={deployments.SUCCESS} />
			<State state={deployments.ACTIVE} />
			<State state={deployments.INACTIVE} />
			<State state={deployments.FAILURE} />
			<State state={deployments.ERROR} />
			<State state={deployments.DESTROYED} />
			<State state={deployments.ABANDONED} />
		</div>
	),
});
export const MergeStates = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={merge.DIRTY} />
			<State state={merge.BEHIND} />
			<State state={merge.BLOCKED} />
			<State state={merge.CLEAN} />
			<State state={merge.UNKNOWN} />
			<State state={merge.UNSTABLE} />
			<State state={merge.HAS_HOOKS} />
			<State state={merge.AUTO} />
			<State state={merge.MANUAL} />
		</div>
	),
});
export const ReviewDecision = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={decisions.REVIEW_REQUIRED} />
			<State state={decisions.CHANGES_REQUESTED} />
			<State state={decisions.APPROVED} />
		</div>
	),
});
export const ChecksResult = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={rollup.PENDING} />
			<State state={rollup.FAILURE} />
			<State state={rollup.SUCCESS} />
			<State state={rollup.CANCELLED} />
			<State state={rollup.NONE} />
		</div>
	),
});
export const Signatures = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={signature.VERIFIED} />
			<State state={signature.PARTIAL} />
			<State state={signature.UNVERIFIED} />
		</div>
	),
});
