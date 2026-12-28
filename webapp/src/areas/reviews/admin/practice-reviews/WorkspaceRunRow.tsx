import { cn } from "cn";
import { ActivityIcon, ClockIcon, PauseIcon } from "lucide-react";
import type { ReactElement } from "react";
import type { ReviewQueue, ReviewQueueItem } from "@/api/types.gen";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { type StatusDef, statusToneClass } from "@/components/patterns/status/status-def";
import {
	REVIEW_CONTINUING_DEF,
	reviewProgressWords,
} from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { TableCell, TableRow } from "@/components/ui/table";
import { durationText } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import { OVERVIEW_TYPE } from "./overview-type-scale";
import { type QueueItemState, queueItemState, secondsUntilRead } from "./review-queue";
import { ReviewPerson } from "./ReviewPerson";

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
	const StateIcon = def.icon;
	const reason = delayLabel(item.delayReason);
	const operation =
		item.operation === null
			? "Work"
			: { CALIBRATION: "Calibration test", MENTORING: "Mentoring", REVIEW: "Review" }[
					item.operation
				];
	return (
		<TableRow variant="static">
			{/* The work wraps within its column so the state and time stay visible. */}
			<TableCell className={cn(QUEUE_CELL, "max-w-0 pr-2 whitespace-normal")}>
				<div className="mb-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground">
					<span>{operation}</span>
					{item.people?.map((person) => (
						<ReviewPerson key={person.accountId} person={person} prefix="For" />
					))}
				</div>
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
			</TableCell>
			<TableCell className={cn(QUEUE_CELL, "min-w-24 pr-2 whitespace-normal", OVERVIEW_TYPE.label)}>
				<span
					className="inline-flex items-center gap-1.5 whitespace-nowrap"
					title={progress === undefined ? def.label : `${def.label}: ${progress}`}
				>
					<StateIcon
						aria-hidden
						className={cn(
							"size-3.5 shrink-0",
							state === "running" && "motion-safe:animate-pulse",
							statusToneClass(def.badgeVariant),
						)}
					/>
					{reason && state === "waiting" ? "Delayed" : def.short}
				</span>
				{progress !== undefined && (
					<span className="block text-xs text-muted-foreground tabular-nums">{progress}</span>
				)}
				{reason && state === "waiting" && (
					<span className="block text-xs text-muted-foreground">{reason}</span>
				)}
			</TableCell>
			<TableCell numeric className={cn(QUEUE_CELL, OVERVIEW_TYPE.label)}>
				{durationText(secondsUntilRead(queue, item.since))}
			</TableCell>
		</TableRow>
	);
}
