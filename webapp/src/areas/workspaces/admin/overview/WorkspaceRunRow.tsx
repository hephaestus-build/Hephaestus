import {
	ClockAlertIcon,
	FlaskConicalIcon,
	MessagesSquareIcon,
	ClipboardCheckIcon,
} from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import type { ReviewQueue, ReviewQueueItem } from "@/api/types.gen";
import {
	queueItemState,
	type QueueItemState,
} from "@/areas/reviews/admin/practice-reviews/review-queue";
import { ReviewPerson } from "@/areas/reviews/admin/practice-reviews/ReviewPerson";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { reviewProgressWords } from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Meter } from "@/components/ui/meter";
import { durationText } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import { formatCostUsd } from "@/lib/money";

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
export function WorkspaceRunRow({
	queue,
	item,
	openReview,
	averageSeconds,
}: {
	queue: ReviewQueue;
	item: ReviewQueueItem;
	averageSeconds?: number;
	openReview: (id: string) => ReactElement;
}) {
	const state = queueItemState(item);
	const progress = reviewProgressWords(item.progress);
	const Icon = reviewedWorkIcon(item.item.kind, item.item.provider ?? undefined);
	const name = itemName(item.item);
	const title = item.item.title ?? item.item.label;

	const reason = delayLabel(item.delayReason);
	const operation =
		item.operation === null
			? "Work"
			: { CALIBRATION: "Calibration", MENTORING: "Mentor after review", REVIEW: "Review" }[
					item.operation
				];
	return (
		<RunRow
			kind={operation}
			averageSeconds={averageSeconds}
			state={state}
			since={item.since}
			asOf={queue.asOf}
			reason={reason}
			progress={
				progress !== undefined &&
				item.progress && (
					<div className="flex items-center gap-2 text-xs text-muted-foreground">
						<Meter
							className="w-16"
							aria-label="Practices finished"
							value={item.progress.practicesEnded}
							max={item.progress.practicesTotal}
						/>
						{progress}
					</div>
				)
			}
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
				<span className="line-clamp-2 min-w-0 wrap-anywhere whitespace-normal">
					<span>{name}</span>
					{name !== title && (
						<>
							<span className="hidden @xl:inline"> · </span>
							<span className="block @xl:inline">{title}</span>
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
		<div className="flex flex-wrap gap-x-2 gap-y-0.5 text-xs text-muted-foreground tabular-nums empty:hidden">
			{run.attempt != null && run.attempt > 1 && <span>Attempt {run.attempt}</span>}
			{run.models != null && <span className="wrap-anywhere">{run.models}</span>}
			{run.tokens != null && <span>{run.tokens.toLocaleString()} tokens</span>}
			{run.cost != null && <span>{formatCostUsd(run.cost)} so far</span>}
		</div>
	);
}

function elapsedTime(since: Date, asOf: Date) {
	const seconds = Math.max(0, Math.floor((asOf.getTime() - since.getTime()) / 1000));
	if (seconds >= 60 && seconds < 600 && seconds % 60 !== 0) {
		return `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
	}
	return durationText(seconds);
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
	averageSeconds,
}: {
	kind: string;
	subject?: ReactNode;
	children: ReactNode;
	state: QueueItemState;
	reason?: string | null;
	progress?: ReactNode;
	since: Date;
	asOf: Date;
	details: ReactNode;
	averageSeconds?: number;
}) {
	const average = state === "running" ? averageSeconds : undefined;
	const seconds = (asOf.getTime() - since.getTime()) / 1000;
	const long = average !== undefined && seconds >= Math.max(average * 2, average + 60);
	const WorkIcon = kind.startsWith("Mentor") ? MessagesSquareIcon : ClipboardCheckIcon;
	const Icon = kind === "Calibration" ? FlaskConicalIcon : WorkIcon;
	const started = since.toLocaleString(undefined, { dateStyle: "medium", timeStyle: "medium" });
	return (
		<li className="grid min-w-0 grid-cols-[minmax(0,1fr)_auto] items-start gap-x-3 gap-y-1 py-3 text-sm @3xl:grid-cols-[minmax(0,1fr)_minmax(0,0.64fr)_7rem] @3xl:items-center">
			<div className="min-w-0 space-y-1">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground">
					<span className="inline-flex items-center gap-1.5 font-medium">
						<Icon aria-hidden className="size-3.5" />
						{kind}
					</span>
					{subject}
				</div>
				<div className="min-w-0 wrap-anywhere">{children}</div>
			</div>
			<div className="col-span-full min-w-0 space-y-1 wrap-anywhere empty:hidden @3xl:col-span-1">
				{state === "waiting" && reason != null && <p className="text-xs font-medium">{reason}</p>}
				{progress}
				{details}
			</div>
			<div className="col-start-2 row-start-1 text-right text-sm whitespace-nowrap tabular-nums @3xl:col-start-3">
				<time
					dateTime={since.toISOString()}
					title={started}
					className={long ? "inline-flex items-center gap-1 font-medium text-warning" : undefined}
				>
					{long && (
						<>
							<ClockAlertIcon aria-hidden className="size-3.5" />
							<span className="sr-only">Long run. </span>
						</>
					)}
					<span className="sr-only">{state} for </span>
					{elapsedTime(since, asOf)}
				</time>
				{average !== undefined && (
					<span className="block text-xs text-muted-foreground">
						30-day avg. {durationText(average)}
					</span>
				)}
			</div>
		</li>
	);
}
