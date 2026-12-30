import { cn } from "cn";
import type { ReactNode } from "react";
import {
	GitLabMergeIcon,
	GitLabCommentsIcon,
	GitLabCheckCircleIcon,
} from "@/components/icons/gitlab-icons";
import type { Register } from "@/integrations/define-integration";
import { Badge } from "@/integrations/gitlab/components/Badge";
import { Counter } from "@/integrations/gitlab/components/Counter";
import { GitLabDiff, type Diff } from "@/integrations/gitlab/components/Diff";
import { GitLabAvatar, type Actor } from "@/integrations/gitlab/components/Identity";
import { GitLabLineRange } from "@/integrations/gitlab/components/LineRange";
import { GitLabNote, type Note } from "@/integrations/gitlab/components/Note";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { StatusHint, State } from "@/integrations/gitlab/components/State";
import { discussion, mergeChecks, review } from "@/integrations/gitlab/components/states";
import { Timestamp } from "@/integrations/gitlab/components/Timestamp";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { formatNumber } from "@/lib/numbers";
import type { Pipeline } from "./pipeline-state";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface Reviewer {
	label?: ReactNode;
	actor: Actor;
	verdict: keyof typeof review;
}
export interface ApprovalRule {
	name: string;
	path?: string;
	required: number;
	approvedBy: readonly Actor[];
	eligible?: readonly Actor[];
}
export type Blocker = keyof typeof blockers;
const blockers = {
	approvals: "All required approvals must be given.",
	discussions: "Open threads must be resolved.",
	changes: "The change requests must be completed or resolved.",
	pipeline: "Pipeline must succeed.",
	conflicts: "Merge conflicts must be resolved.",
	rebase: "Merge request must be rebased.",
	draft: "Merge request must not be a draft.",
	dependency: "Merge request dependencies must be merged.",
	checks: "Status checks must pass.",
};
export type MergeBox =
	| { kind: "checking" }
	| { kind: "bypassed"; reason: Blocker; passed: readonly Blocker[] }
	| { kind: "blocked"; reasons: readonly [Blocker, ...Blocker[]] }
	| { kind: "ready"; squash: boolean; deleteSource: boolean; target: string; commits: number }
	| { kind: "auto"; by: Actor }
	| { kind: "train"; position: number; target: string }
	| {
			kind: "merged";
			by: Actor;
			sha: string;
			target: string;
			age: string;
			deleted?: boolean;
			squashed?: boolean;
			closes?: number;
			pipeline?: Pipeline;
	  };

export function GitLabReviewers({
	reviewers,
	register,
	level,
}: {
	reviewers: readonly Reviewer[];
	register: Register;
	/** Set it where the list is a section of a page. */
	level?: 2 | 3;
}) {
	const Title = level === undefined ? "b" : (`h${level}` as const);
	return (
		<div className={cn(css.base, css.reviewers, register === "compact" && css.dense)}>
			<Title className={css.strong}>
				{reviewers.length === 1 ? "Reviewer" : `${formatNumber(reviewers.length)} Reviewers`}
			</Title>
			{reviewers.map(({ actor, verdict, label }) => {
				const value = review[verdict];
				const Icon = value.icon;
				return (
					<div key={actor.id ?? actor.handle} className={css.reviewer}>
						<GitLabAvatar actor={actor} />
						<bdi className={css.grow}>{label ?? actor.name}</bdi>
						{register === "native" ? (
							<StatusHint label={`${actor.name} · ${value.label}`}>
								<Icon className={value.ink === tone.neutral ? css.strongInk : value.ink} />
							</StatusHint>
						) : (
							<Badge value={value} register="compact" />
						)}
					</div>
				);
			})}
		</div>
	);
}

export function GitLabRules({
	rules,
	register,
}: {
	rules: readonly ApprovalRule[];
	register: Register;
}) {
	const satisfied = rules.some((rule) => rule.required > 0)
		? "All required approvals given"
		: "Approval is optional";
	const unmet = rules.filter((rule) => rule.approvedBy.length < rule.required).length;
	return (
		<div className={cn(css.base, css.panel, register === "compact" && css.dense)}>
			<div className={css.inset}>
				{unmet > 0 ? <icon.Approval /> : <icon.ApprovalSolid className={tone.success} />}
				<b>
					{unmet === 0
						? satisfied
						: formatNumber(unmet) + (unmet === 1 ? " approval rule left" : " approval rules left")}
				</b>
			</div>
			{rules.map(({ name, path, required, approvedBy, eligible }) => (
				<div key={name + path} className={css.rule}>
					<div className={css.row}>
						<span className={cn(css.stack, css.grow)}>
							<bdi>{name}</bdi>
							{path !== undefined && (
								<bdi dir="ltr" className={css.code}>
									{path}
								</bdi>
							)}
						</span>
						<span>
							{required === 0
								? "Optional"
								: `${formatNumber(approvedBy.length)} of ${formatNumber(required)}`}
						</span>
						{required === 0 && <icon.Approval />}
						{required > 0 &&
							(approvedBy.length >= required ? (
								<GitLabCheckCircleIcon className={tone.success} />
							) : (
								<icon.DottedCircle />
							))}
					</div>
					{eligible && eligible.length > 0 && (
						<div className={cn(css.row, css.subtle)}>
							Eligible approvers
							{eligible.map((actor) => (
								<span className={css.row} key={actor.handle}>
									<GitLabAvatar actor={actor} size={glSize.icon} />
									<bdi>@{actor.handle}</bdi>
								</span>
							))}
						</div>
					)}
					{approvedBy.length > 0 && (
						<div className={cn(css.row, css.subtle)}>
							Approved by
							{approvedBy.map((actor) => (
								<span className={css.row} key={actor.handle}>
									<GitLabAvatar actor={actor} size={glSize.icon} />
									<bdi>{actor.name}</bdi>
								</span>
							))}
						</div>
					)}
				</div>
			))}
		</div>
	);
}

export function GitLabMergeBox({ box, register }: { box: MergeBox; register: Register }) {
	const compact = register === "compact";
	if (box.kind === "merged") {
		return (
			<div className={cn(css.base, css.panel, compact && css.dense)}>
				<div className={cn(css.bar, css.merged)}>
					<span className={css.mergeIcon}>
						<GitLabMergeIcon className={tone.info} />
					</span>
					<div className={cn(css.row, css.grow)}>
						<b>Merged by</b>
						<span className={css.pair}>
							<GitLabAvatar actor={box.by} size={glSize.icon} />
							<bdi className={cn(css.strong, css.link)}>{box.by.name}</bdi>
						</span>
						<span className={css.subtle}>{box.age}</span>
					</div>
				</div>
				<div className={cn(css.inset, css.mergeInfo)}>
					<div className={css.stack}>
						{!compact && <b>Merge details</b>}
						<ul className={css.subtle}>
							<li>
								Changes merged into{" "}
								<GitLabReference register={register} value={{ kind: "branch", name: box.target }} />{" "}
								with{" "}
								<GitLabReference register={register} value={{ kind: "commit", sha: box.sha }} />
								{box.squashed === true && (
									<span className={css.subtle}>(commits were squashed)</span>
								)}
							</li>
							{box.deleted === true && <li>Deleted the source branch.</li>}
							{box.closes !== undefined && (
								<li>
									Closed issue{" "}
									<GitLabReference value={{ kind: "issue", iid: box.closes }} register={register} />
								</li>
							)}
						</ul>
					</div>
				</div>
			</div>
		);
	}
	const status = mergeChecks[box.kind];
	return (
		<div className={cn(css.base, css.panel, compact && css.dense)}>
			<div className={css.inset}>
				<State value={status} size={compact ? glSize.icon : glSize.large} />
				<span className={css.grow}>
					<b>{status.label}</b>
					{box.kind === "blocked" && (
						<>
							: {formatNumber(box.reasons.length)} {box.reasons.length === 1 ? "check" : "checks"}{" "}
							failed
						</>
					)}
					{box.kind === "bypassed" && <>: Override added</>}
					{box.kind === "auto" && (
						<>
							{" "}
							by <bdi>{box.by.name}</bdi>
						</>
					)}
					{box.kind === "train" && (
						<>
							{" "}
							· Position {formatNumber(box.position)} · <bdi className={css.code}>{box.target}</bdi>
						</>
					)}
				</span>
			</div>
			{box.kind === "blocked" &&
				box.reasons.map((reason) => (
					<div className={css.blocker} key={reason}>
						<icon.StatusFailed className={tone.danger} size={glSize.micro} />
						<span className={css.grow}>{blockers[reason]}</span>
					</div>
				))}
			{box.kind === "bypassed" && (
				<>
					<div className={css.blocker}>
						<icon.StatusAlert className={tone.warning} size={glSize.micro} />
						<span className={css.grow}>{blockers[box.reason]}</span>
						<span className={css.subtle}>Bypassed</span>
					</div>
					{box.passed.map((reason) => (
						<div key={reason} className={css.blocker}>
							<icon.StatusSuccess className={tone.success} size={glSize.micro} />
							<span>{blockers[reason]}</span>
						</div>
					))}
				</>
			)}
			{box.kind === "ready" && (
				<div className={css.rule}>
					<div className={css.row}>
						<icon.Commit />
						<span>
							{formatNumber(box.commits)} {box.commits === 1 ? "commit" : "commits"} into{" "}
							<bdi className={css.code}>{box.target}</bdi>
						</span>
					</div>
					<div className={css.subtle}>
						{box.squash ? "Squash commits" : "Keep individual commits"} ·{" "}
						{box.deleteSource ? "Delete source branch" : "Keep source branch"}
					</div>
				</div>
			)}
		</div>
	);
}

export type Suggestion = { diff: Diff; offsets?: { old: number; next: number } } & (
	| { kind: "proposed" | "outdated" }
	| { kind: "applied"; sha: string; by: Actor }
);
export function GitLabSuggestion({
	suggestion,
	register,
}: {
	suggestion: Suggestion;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.panel, register === "compact" && css.dense)}>
			<div className={css.bar}>
				<icon.FileModified />
				<b>Suggested change</b>
				{suggestion.kind === "applied" && (
					<>
						<Badge register={register} value={discussion.applied} /> by{" "}
						<bdi>{suggestion.by.name}</bdi>
						<GitLabReference value={{ kind: "commit", sha: suggestion.sha }} register={register} />
					</>
				)}
				{suggestion.kind === "outdated" && <span className={css.tag}>Outdated</span>}
			</div>
			<GitLabDiff diff={suggestion.diff} offsets={suggestion.offsets} register={register} />
		</div>
	);
}
export interface Thread {
	diff?: Diff;
	comment: Note;
	suggestion?: Suggestion;
	replies: readonly Note[];
	resolution: "open" | { by: Actor; age: string };
}
export function GitLabThread({
	thread,
	register,
	expanded = false,
}: {
	thread: Thread;
	register: Register;
	expanded?: boolean;
}) {
	const { diff, comment, suggestion, replies, resolution } = thread;
	const body = (
		<>
			<GitLabNote note={comment} register={register} />
			{suggestion && (
				<div className={css.suggestion}>
					<GitLabSuggestion suggestion={suggestion} register={register} />
				</div>
			)}
			{replies.map((reply, i) => (
				<GitLabNote key={i} note={reply} register={register} />
			))}
		</>
	);
	const content = diff ? (
		<GitLabDiff diff={diff} register={register}>
			{body}
		</GitLabDiff>
	) : (
		body
	);
	return (
		<div className={cn(css.base, css.panel, css.thread, register === "compact" && css.dense)}>
			{resolution !== "open" && !expanded ? (
				<details className={css.disclosure}>
					<summary>
						<span className={css.inset}>
							{comment.author && (
								<span className={css.pair}>
									<GitLabAvatar
										actor={comment.author}
										size={register === "compact" ? glSize.icon : glSize.large}
									/>
									<bdi className={css.strong}>{comment.author.name}</bdi>
								</span>
							)}
							<span>
								started a thread
								{diff?.location !== undefined && (
									<>
										{" "}
										on <bdi className={css.code}>{diff.location}</bdi>
									</>
								)}
							</span>
							{diff?.selection && <GitLabLineRange selection={diff.selection} />}
							<Timestamp age={comment.age} at={comment.at} />
						</span>
					</summary>
					{content}
				</details>
			) : (
				content
			)}
			<div className={css.rule}>
				<div className={css.row}>
					{resolution === "open" ? (
						<Badge value={discussion.open} register={register} />
					) : (
						<>
							<Badge value={discussion.resolved} register={register} /> by{" "}
							<bdi>{resolution.by.name}</bdi> <span className={css.subtle}>{resolution.age}</span>
						</>
					)}
					<span className={cn(css.row, css.subtle)}>
						<GitLabCommentsIcon size={glSize.inline} />
						{formatNumber(replies.length)} {replies.length === 1 ? "reply" : "replies"}
					</span>
				</div>
			</div>
		</div>
	);
}

const reasons = {
	Comment: "Leave feedback without approving this merge request.",
	Approve: "Approve the changes and leave feedback.",
	"Request changes": "Ask the author to address the feedback before merging.",
};

export function GitLabPendingReview({
	notes,
	verdict,
	register,
	summary,
}: {
	summary?: string;
	notes: readonly Note[];
	verdict: keyof typeof reasons;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.panel, css.thread, register === "compact" && css.dense)}>
			<div className={css.bar}>
				<b className={css.title}>Submit your review</b>
			</div>
			<div className={css.inset}>
				<div className={css.stack}>
					<b className={css.sectionTitle}>Review approval</b>
					<div className={css.verdict}>
						<span className="sr-only">Selected verdict</span>
						{verdict}
						<div className={css.subtle}>{reasons[verdict]}</div>
					</div>
					{summary !== undefined && (
						<div className={cn(css.prose, css.reviewMessage)}>{summary}</div>
					)}
				</div>
			</div>
			<div className={css.reviewList}>
				<div className={css.row}>
					<Counter count={notes.length} />
					<b className={css.sectionTitle}>
						{notes.length === 1 ? "pending comment" : "pending comments"}
					</b>
				</div>
				<ol className={css.timeline}>
					{notes.map((note, i) => (
						<li key={i} className={css.activity}>
							<span className={css.eventIcon}>
								{note.location === undefined ? <GitLabCommentsIcon /> : <icon.DocCode />}
							</span>
							<div className={cn(css.stack, css.grow)}>
								<div className={css.row}>
									<bdi className={css.link}>{note.location ?? "Your new comment"}</bdi>
									{note.selection && <GitLabLineRange selection={note.selection} />}
								</div>
								<div className={css.prose}>{note.text}</div>
							</div>
						</li>
					))}
				</ol>
			</div>
		</div>
	);
}
