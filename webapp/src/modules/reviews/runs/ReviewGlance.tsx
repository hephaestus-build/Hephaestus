import { cn } from "cn";
import { CircleDotDashedIcon } from "lucide-react";
import type { ReactNode } from "react";
import {
	definitionFor,
	statusToneClass,
	type BadgeVariant,
	type StatusDef,
} from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { ItemReference } from "@/domain/items/ItemReference";
import { NOT_REVIEWED_DEF, OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";
import {
	type KnownReviewStatus,
	OWN_REVIEW_STATUS_DEFS,
	REVIEW_STATUS_DEFS,
} from "@/domain/reviews/review-status-defs";
import { durationText, exactDurationText, formatDateTime } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import {
	hasEnded,
	type ReviewState,
	type TallyKey,
	shownState,
	tally,
	unansweredWorkflows,
	uncheckedPractices,
} from "./review-tally";
import { activeSteps } from "./run-times";
import type { LiveReviewData } from "./shared/live-review";
import { costText, STEP_STATE_DEFS } from "./shared/live-review-defs";

const FILL: Record<BadgeVariant, string> = {
	default: "bg-foreground",
	secondary: "bg-muted-foreground/40",
	destructive: "bg-destructive",
	outline: "border border-dashed border-muted-foreground/60",
	success: "bg-success",
	warning: "bg-warning",
};

export function tallyDef(key: TallyKey): StatusDef {
	if (key === "open") {
		return { ...STEP_STATE_DEFS.running, label: "In progress" };
	}
	return key === "unchecked" ? NOT_REVIEWED_DEF : definitionFor(OUTCOME_DEFS, key);
}

function Fact({ label, children }: { label: string; children: ReactNode }) {
	return (
		<div className="flex min-w-0 flex-col">
			<dt className="text-xs text-muted-foreground">{label}</dt>
			<dd className="min-w-0 font-medium tabular-nums">{children}</dd>
		</div>
	);
}

export interface ReviewGlanceProps {
	review: LiveReviewData;
	/** The clock of the page, so an open review ages. */
	now: number;
	actions?: ReactNode;
}

/** What was reviewed, where the review stands and what it found, before any step. */
export function ReviewGlance({ review, now, actions }: ReviewGlanceProps) {
	const counts = tally(review.checks);
	const total = review.checks.length;
	const started = review.startedAt?.getTime();
	const elapsed =
		started === undefined ? undefined : ((review.endedAt?.getTime() ?? now) - started) / 1000;
	const state = shownState(review);
	const unchecked = uncheckedPractices(review.checks);
	const unanswered = hasEnded(review.state) ? unansweredWorkflows(review.workflows) : 0;
	const active = review.runs.flatMap((run) =>
		activeSteps(run.steps).map((step) => ({ run, step })),
	);
	return (
		<section aria-label="Summary" className="grid min-w-0 gap-4">
			<div className="flex min-w-0 flex-wrap items-start justify-between gap-3">
				<div className="grid min-w-0 gap-1.5">
					<div className="min-w-0 text-base">
						<ItemReference to={review.work} level="rich" />
					</div>
					<p className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground">
						<StatusBadge def={reviewStateDef(state, review.personal === true)} />
						{state === "partial" && unchecked > 0 && (
							<span className="text-foreground">
								{formatNumber(unchecked)} {unchecked === 1 ? "practice" : "practices"} not reviewed
							</span>
						)}
						{unanswered > 0 && (
							<span className="text-foreground">
								{formatNumber(unanswered)} {unanswered === 1 ? "workflow" : "workflows"} without a
								full answer
							</span>
						)}
						{review.version !== undefined && <span>{review.version}</span>}
						{review.startedBy && (
							<span className="inline-flex min-w-0 flex-wrap items-center gap-1">
								{review.startedBy.cause}
								{review.startedBy.person && (
									<ItemReference to={review.startedBy.person} level="named" />
								)}
							</span>
						)}
						<time dateTime={review.queuedAt.toISOString()}>{formatDateTime(review.queuedAt)}</time>
					</p>
				</div>
				{actions !== undefined && (
					<div data-slot="level-actions" className="flex flex-wrap gap-2">
						{actions}
					</div>
				)}
			</div>
			{review.reason !== undefined && <p className="text-sm">{review.reason}</p>}
			{review.feedback?.map((sentence) => (
				<p key={sentence} className="text-sm">
					{sentence}
				</p>
			))}
			{total > 0 && (
				<div className="grid gap-2">
					<div
						aria-hidden
						className="flex h-2.5 w-full gap-0.5 overflow-hidden rounded-full"
						data-agent-hidden=""
					>
						{counts.map(({ key, count }) => (
							<span
								key={key}
								className={cn(
									"h-full min-w-1.5 grow-(--count) basis-0 rounded-xs",
									FILL[tallyDef(key).badgeVariant],
									key === "open" && "motion-safe:animate-pulse",
								)}
								style={{ "--count": count }}
							/>
						))}
					</div>
					<ul className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
						{counts.map(({ key, count }) => {
							const { icon: Icon, label, badgeVariant } = tallyDef(key);
							return (
								<li key={key} className="inline-flex items-center gap-1.5">
									<Icon aria-hidden className={cn("size-4", statusToneClass(badgeVariant))} />
									<span className="font-medium tabular-nums">{formatNumber(count)}</span>
									<span className="text-muted-foreground">{label.toLowerCase()}</span>
								</li>
							);
						})}
					</ul>
				</div>
			)}
			{active.length > 0 && (
				<p className="min-w-0 text-sm" data-agent-hidden="">
					<span className="text-muted-foreground">Now · </span>
					{active.slice(0, 3).map(({ run, step }, index) => (
						<span key={`${run.id}/${step.id}`}>
							{index > 0 && " · "}
							{review.runs.length > 1 && (
								<span className="text-muted-foreground">{run.name}: </span>
							)}
							{step.name}
							{step.note !== undefined && (
								<span className="text-muted-foreground"> ({step.note})</span>
							)}
						</span>
					))}
					{active.length > 3 && (
						<span className="text-muted-foreground"> · {formatNumber(active.length - 3)} more</span>
					)}
				</p>
			)}
			<dl className="flex flex-wrap gap-x-8 gap-y-2 text-sm">
				<Fact label="Workflows">
					{formatNumber(Math.max(review.workflows.length, review.runs.length))}
				</Fact>
				{total > 0 && (
					<Fact label="Practices">
						{formatNumber(new Set(review.checks.map((check) => check.practice)).size)}
					</Fact>
				)}
				{elapsed !== undefined && (
					<Fact label={review.endedAt ? "Duration" : "Running for"}>
						{/* The clock of an open review moves in steps, so its time is said to the minute. */}
						{review.endedAt ? exactDurationText(elapsed) : durationText(elapsed)}
					</Fact>
				)}
				{review.cost !== undefined && (
					<Fact label="Cost">
						{costText(review.cost)}
						{review.cost !== null && (review.unpriced ?? 0) > 0 && (
							<span className="block text-xs font-normal text-muted-foreground">
								{review.unpriced === 1
									? "Price of 1 workflow unavailable"
									: `Prices of ${formatNumber(review.unpriced ?? 0)} workflows unavailable`}
							</span>
						)}
					</Fact>
				)}
				{review.tokens !== undefined && review.tokens > 0 && (
					<Fact label="Tokens">{formatNumber(review.tokens)}</Fact>
				)}
			</dl>
		</section>
	);
}

const REVIEW_STATUS = {
	queued: "QUEUED",
	running: "RUNNING",
	finished: "COMPLETE",
	partial: "PARTIAL",
	failed: "FAILED",
	stopped: "CANCELLED",
} satisfies Record<Exclude<ReviewState, "stopping">, KnownReviewStatus>;

const CANCELING_DEF = {
	label: "Canceling",
	icon: CircleDotDashedIcon,
	badgeVariant: "outline",
	description: "Someone canceled the review. Its workflows end their current step.",
} satisfies StatusDef;

/** The status of a review, in the words that the reader's other pages use for it. */
export function reviewStateDef(state: ReviewState, personal: boolean): StatusDef {
	if (state === "stopping") {
		return CANCELING_DEF;
	}
	return (personal ? OWN_REVIEW_STATUS_DEFS : REVIEW_STATUS_DEFS)[REVIEW_STATUS[state]];
}
