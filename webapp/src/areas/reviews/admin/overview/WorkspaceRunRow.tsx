import { ClockAlertIcon } from "lucide-react";
import type { ReactElement } from "react";
import type { ReviewQueue, ReviewQueueItem, ReviewFlowStage } from "@/api/types.gen";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { InlineLink } from "@/components/ui/inline-link";
import { itemName } from "@/lib/item-kinds";
import { elapsedTime, labels, stageTime } from "./review-flow";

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
/** The time shown is the age of this step. The track ends where nine in ten first attempts have finished. */
export function WorkspaceRunRow({
	queue,
	item,
	openReview,
	stage,
	since: stepSince,
}: {
	queue: ReviewQueue;
	item: ReviewQueueItem;
	openReview: (id: string) => ReactElement;
	stage?: ReviewFlowStage;
	since?: Date;
}) {
	const since = stepSince ?? item.since;
	const Icon = reviewedWorkIcon(item.item.kind, item.item.provider ?? undefined);
	const name = itemName(item.item);
	const title = item.item.title ?? item.item.label;
	const seconds = Math.max(0, (queue.asOf.getTime() - since.getTime()) / 1000);
	const high = stage?.p90;
	const over = high != null && seconds > high;
	const fallback = { REVIEW: "Reviewing", MENTORING: "Preparing feedback", CALIBRATION: "Testing" };
	const step = stage
		? labels[stage.name]
		: (delayLabel(item.delayReason) ?? fallback[item.operation ?? "REVIEW"]);
	return (
		<li className="grid min-w-0 grid-cols-[1fr_auto] items-center gap-x-3 gap-y-1 py-2 text-sm @2xl:grid-cols-[minmax(0,1fr)_10rem_8rem_6rem]">
			<InlineLink
				className="inline-flex max-w-full min-w-0 items-center"
				tone="prose"
				title={title}
				render={openReview(item.reviewId)}
			>
				<Icon aria-hidden className="me-1.5 size-4 shrink-0" />
				<span className="truncate">
					{name}
					{name !== title && <> · {title}</>}
				</span>
			</InlineLink>
			<div className="row-start-2 flex items-center gap-2 text-xs text-muted-foreground @2xl:row-start-auto">
				{step}
				{(item.attempt ?? 0) >= 3 && (
					<span className="font-medium text-warning">Try {item.attempt}</span>
				)}
			</div>
			<div className="col-start-2 row-start-2 w-32 @2xl:col-start-auto @2xl:row-start-auto @2xl:w-full">
				{over && (
					<span className="block text-right text-xs text-muted-foreground">
						90% within {stageTime(high)}
					</span>
				)}
				{!over && stage?.median != null && (
					<span className="block text-right text-xs text-muted-foreground">
						Median {stageTime(stage.median)}
					</span>
				)}
			</div>
			<time
				dateTime={since.toISOString()}
				className={`inline-flex items-center justify-end gap-1 whitespace-nowrap tabular-nums ${
					over ? "font-medium text-warning" : ""
				}`}
			>
				{over && (
					<>
						<ClockAlertIcon aria-hidden className="size-3.5" />
						<span className="sr-only">Above the usual range</span>
					</>
				)}
				{elapsedTime(since, queue.asOf)}
			</time>
		</li>
	);
}
