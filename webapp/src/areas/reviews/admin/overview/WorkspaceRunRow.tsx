import { ClockAlertIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";
import type { ReviewQueue, ReviewQueueItem, ReviewFlowStage } from "@/api/types.gen";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { InlineLink } from "@/components/ui/inline-link";
import { itemName } from "@/lib/item-kinds";
import { elapsedTime, labels, stageTime } from "@/lib/review-flow";
import { longerThanUsual, nextReview } from "./review-flow";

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
			return "On hold for budget";
		}
		default: {
			return null;
		}
	}
}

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
	const fallback = { REVIEW: "Reviewing", MENTORING: "Preparing feedback", CALIBRATION: "Testing" };
	let step = stage ? (labels[stage.name] ?? stage.name) : fallback[item.operation ?? "REVIEW"];
	if (item.status === "QUEUED") {
		step = delayLabel(item.delayReason) ?? "Waiting";
		if (nextReview(queue)?.jobId === item.jobId) {
			step = "Waiting · Next up";
		}
	}
	return (
		<RunLine step={step} since={since} asOf={queue.asOf} attempt={item.attempt} high={stage?.p90}>
			<InlineLink
				className="inline-flex max-w-full min-w-0 items-center"
				title={title}
				render={openReview(item.reviewId)}
			>
				<Icon aria-hidden className="me-1.5 size-4 shrink-0" />
				<span className="line-clamp-2 @2xl:block @2xl:truncate">
					<span className="@max-4xl:sr-only">{name}</span>
					<span className="@4xl:hidden" aria-hidden>
						{item.item.label}
					</span>
					{name !== title && title !== item.item.label && <> · {title}</>}
				</span>
			</InlineLink>
		</RunLine>
	);
}

export function RunLine({
	children,
	step,
	since,
	asOf,
	attempt,
	high,
}: {
	children: ReactNode;
	step: string;
	since: Date;
	asOf?: Date;
	attempt?: number | null;
	high?: number;
}) {
	const over = longerThanUsual(since, asOf, high);
	return (
		<li className="grid min-w-0 grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-1 py-2 text-sm @2xl:grid-cols-[minmax(0,1fr)_10rem_6rem_6rem]">
			<div className="flex min-w-0 items-center gap-1.5 wrap-anywhere">{children}</div>
			<div className="row-start-2 flex flex-wrap items-center gap-x-2 text-xs text-muted-foreground @2xl:row-start-auto">
				{step}
				{(attempt ?? 0) >= 3 && <span className="font-medium text-warning">Attempt {attempt}</span>}
			</div>
			<time
				dateTime={since.toISOString()}
				className={`col-start-2 row-start-1 inline-flex items-center justify-end gap-1 whitespace-nowrap tabular-nums @2xl:col-start-auto @2xl:row-start-auto ${over ? "font-medium text-warning" : ""}`}
			>
				{over && (
					<>
						<ClockAlertIcon aria-hidden className="size-3.5" />
						<span className="sr-only">Above the usual range</span>
					</>
				)}
				{asOf ? elapsedTime(since, asOf) : "—"}
			</time>
			<span className="text-right text-xs text-muted-foreground">
				{high == null ? (
					<span className="@max-2xl:hidden">—</span>
				) : (
					<>
						<span className="@2xl:sr-only">Usually under </span>
						{stageTime(high)}
					</>
				)}
			</span>
		</li>
	);
}
