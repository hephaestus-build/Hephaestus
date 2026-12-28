import { cn } from "cn";
import { ActivityIcon, ClockIcon, PauseIcon, ChevronRightIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import type { ReviewQueue, ReviewQueueItem } from "@/api/types.gen";
import { OVERVIEW_TYPE } from "@/areas/reviews/admin/practice-reviews/overview-type-scale";
import {
	type QueueItemState,
	queueItemState,
} from "@/areas/reviews/admin/practice-reviews/review-queue";
import { ReviewPerson } from "@/areas/reviews/admin/practice-reviews/ReviewPerson";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { type StatusDef, statusToneClass } from "@/components/patterns/status/status-def";
import {
	REVIEW_CONTINUING_DEF,
	reviewProgressWords,
} from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleTrigger, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Spinner } from "@/components/ui/spinner";
import { TableCell, TableRow } from "@/components/ui/table";
import { durationText } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import { formatCostUsd } from "@/lib/money";

const QUEUE_CELL = "px-0 py-2";
export function delayLabel(hold?: string | null) {
	switch (hold ?? "") {
		case "SCHEDULED": {
			return "Next attempt scheduled";
		}
		case "SANDBOX_ROOM": {
			return "Waiting for a sandbox";
		}
		case "MODEL_POOL": {
			return "Waiting for capacity";
		}
		case "SOURCE": {
			return "Waiting for the provider";
		}
		case "SOURCE_PAUSED": {
			return "Provider paused";
		}
		case "BUDGET": {
			return "Budget hold";
		}
		default: {
			return null;
		}
	}
}
/**
 * The status of a row: the review registry's words for running and queued, and a hold of its own,
 * since a review held for budget waits for the cap and not for a worker.
 */
const QUEUE_ITEM_DEFS: Record<QueueItemState, StatusDef & { short: string }> = {
	running: {
		label: "Running",
		short: "Running",
		icon: ActivityIcon,
		badgeVariant: "secondary",
		description: "Being run now.",
	},
	waiting: {
		label: "Waiting",
		short: "Waiting",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description: "In the queue.",
	},
	held: {
		label: "On hold for budget",
		short: "On hold",
		icon: PauseIcon,
		badgeVariant: "destructive",
		description: "The monthly AI budget is used up or not chosen yet, so this review waits for it.",
	},
};

export function WorkspaceRunRow({
	queue,
	item,
	openReview,
}: {
	queue: ReviewQueue;
	item: ReviewQueueItem;
	openReview: (id: string) => ReactElement;
}) {
	const state = queueItemState(item);
	// A review between attempts waits like any other, but it moved on: saying only "Waiting" reads as stuck.
	const def =
		state === "waiting" && item.progress?.continuing === true
			? { ...REVIEW_CONTINUING_DEF, short: REVIEW_CONTINUING_DEF.label }
			: QUEUE_ITEM_DEFS[state];
	const progress = reviewProgressWords(item.progress);
	const Icon = reviewedWorkIcon(item.item.kind, item.item.provider ?? undefined);
	const name = itemName(item.item);
	const title = item.item.title ?? item.item.label;

	const reason = delayLabel(item.delayReason);
	const operation =
		item.operation === null
			? "Work"
			: { CALIBRATION: "Calibration test", MENTORING: "Preparing feedback", REVIEW: "Review" }[
					item.operation
				];
	return (
		<RunRow
			kind={operation}
			state={state}
			since={item.since}
			asOf={queue.asOf}
			reason={reason}
			label={def.short}
			progress={progress}
			subject={item.people?.map((person) => (
				<ReviewPerson key={person.accountId} person={person} prefix="For" />
			))}
			details={<RunFacts run={item} />}
		>
			<InlineLink
				tone="action"
				className="max-w-full items-start text-start"
				title={title}
				render={openReview(item.reviewId)}
			>
				<Icon className="mt-0.5 size-3.5 shrink-0" aria-hidden />
				<span className="min-w-0 wrap-anywhere whitespace-normal">
					<span>{name}</span>
					{name !== title && (
						<>
							<span className="hidden @xl:inline"> · </span>
							<span className="line-clamp-2 @xl:inline">{title}</span>
						</>
					)}
				</span>
			</InlineLink>
		</RunRow>
	);
}

export function RunFacts({
	run,
}: {
	run: {
		attempt?: number | null;
		models?: string | null;
		tokens?: number | null;
		cost?: number | null;
	};
}) {
	return (
		<div className="flex flex-wrap gap-x-4 gap-y-1 text-sm tabular-nums">
			{run.attempt != null && <span>Attempt {run.attempt}</span>}
			{run.models != null && <span className="wrap-anywhere">{run.models}</span>}
			{run.tokens != null && <span>{run.tokens.toLocaleString()} tokens</span>}
			{run.cost != null && <span>{formatCostUsd(run.cost)} so far</span>}
		</div>
	);
}

export function RunRow({
	kind,
	subject,
	children,
	state,
	reason,
	progress,
	since,
	asOf,
	details,
	label,
}: {
	kind: string;
	subject?: ReactNode;
	children: ReactNode;
	state: QueueItemState;
	reason?: string | null;
	progress?: string;
	since: Date;
	asOf: Date;
	details: ReactNode;
	label?: string;
}) {
	const def = QUEUE_ITEM_DEFS[state];
	const StateIcon = state === "running" ? Spinner : def.icon;
	const started = since.toLocaleString(undefined, { dateStyle: "medium", timeStyle: "medium" });
	return (
		<Collapsible render={<tbody className="last:[&>tr:last-child]:border-0" />}>
			<TableRow variant="static">
				<TableCell className={cn(QUEUE_CELL, "max-w-0 pr-2 whitespace-normal")}>
					<div className="flex items-start gap-1">
						<CollapsibleTrigger
							render={<Button size="icon-sm" variant="ghost" className="group/run" />}
							aria-label={`${kind} details · ${started}`}
						>
							<ChevronRightIcon className="size-4 group-data-open/run:rotate-90" />
						</CollapsibleTrigger>
						<div className="min-w-0">
							<div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground">
								<span>{kind}</span>
								{subject}
							</div>
							<div className="text-sm wrap-anywhere">{children}</div>
						</div>
					</div>
				</TableCell>
				<TableCell className={cn(QUEUE_CELL, "w-28 pr-2 whitespace-normal", OVERVIEW_TYPE.label)}>
					<span className="inline-flex items-center gap-1.5 whitespace-nowrap">
						<StateIcon
							aria-hidden
							className={cn(
								"size-3.5 shrink-0",

								statusToneClass(def.badgeVariant),
							)}
						/>
						{reason != null && state === "waiting" ? "Delayed" : (label ?? def.short)}
					</span>
					{progress !== undefined && (
						<span className="block text-xs text-muted-foreground">{progress}</span>
					)}
					{reason != null && state === "waiting" && (
						<span className="block text-xs text-muted-foreground">{reason}</span>
					)}
				</TableCell>
				<TableCell numeric className={cn(QUEUE_CELL, OVERVIEW_TYPE.label)}>
					{durationText(Math.max(0, asOf.getTime() - since.getTime()) / 1000)}
				</TableCell>
			</TableRow>
			<CollapsibleContent render={<TableRow variant="static" />}>
				<TableCell colSpan={3} className="space-y-2 bg-muted/30 px-3 whitespace-normal">
					<p className="text-xs text-muted-foreground">
						{state === "running" ? "Started" : "Since"} {started}
						{reason == null ? "" : ` · ${reason}`}
					</p>
					{details}
				</TableCell>
			</CollapsibleContent>
		</Collapsible>
	);
}
