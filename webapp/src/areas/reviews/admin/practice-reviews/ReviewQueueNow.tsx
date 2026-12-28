import { ClockIcon, ListOrderedIcon, LoaderIcon, PauseIcon, TriangleAlertIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import type { ReviewQueue, ReviewQueueItem, ServerActivityQueue } from "@/api/types.gen";
import { type InfoLine, InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { type StatusDef, statusToneClass } from "@/components/patterns/status/status-def";
import {
	REVIEW_CONTINUING_DEF,
	reviewProgressWords,
} from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { asDate, durationText } from "@/lib/dates";
import { itemKindIcon, itemName } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";
import { FEWER_THAN_SMALLEST } from "@/lib/small-counts";

import { type CardFigure, FigureCaption, FigureRow } from "./CardFigures";
import { OVERVIEW_TYPE } from "./overview-type-scale";
import { QUEUE_WAIT_THRESHOLDS } from "./review-attention-thresholds";
import { reviewLevel } from "./review-levels";
import {
	oldestWaitSeconds,
	QUEUE_ROWS,
	type QueueItemState,
	type QueueState,
	queueItemState,
	queueTotal,
	secondsUntilRead,
	waitsLong,
} from "./review-queue";
import { ReviewListLink } from "./ReviewListLink";

/** The queue as it stands now, read apart from the range: it is the same whatever the range. */
export type ReviewQueueState = PanelState<{ queue: ReviewQueue }>;

export interface ReviewQueueNowProps {
	workspaceSlug: string;
	state: ReviewQueueState;
	openReview?: (reviewId: string) => ReactElement;
}

const reviewDrawer = (reviewId: string) => <DetailStackLink entry={reviewLevel(reviewId)} single />;

interface ServerReviewQueueNowProps {
	state: PanelState<{ queue: ServerActivityQueue; asOf: Date }>;
}

/**
 * The status of a row: the review registry's words for running and queued, and a hold of its own,
 * since a review held for budget waits for the cap and not for a worker.
 */
const QUEUE_ITEM_DEFS: Record<QueueItemState, StatusDef & { short: string }> = {
	running: {
		label: "Running",
		short: "Running",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "Being run now.",
	},
	waiting: {
		label: "Waiting",
		short: "Waiting",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description: "Waiting for capacity.",
	},
	held: {
		label: "On hold for budget",
		short: "On hold",
		icon: PauseIcon,
		badgeVariant: "destructive",
		description: "The monthly AI budget is used up or not chosen yet, so this review waits for it.",
	},
};

export function ReviewQueueNow(props: ReviewQueueNowProps) {
	return <QueueNow {...props} />;
}

export function ServerReviewQueueNow(props: ServerReviewQueueNowProps) {
	return <QueueNow {...props} />;
}

function QueueNow(props: ReviewQueueNowProps | ServerReviewQueueNowProps) {
	const { state } = props;
	let body: ReactNode;
	if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the queue"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (state.status === "loading") {
		body = (
			<div aria-busy="true" className="flex flex-col gap-2">
				<span className="sr-only">Loading the queue…</span>
				<Skeleton className="h-9 w-full" />
				<Skeleton className="h-4 w-40" />
			</div>
		);
	} else if ("workspaceSlug" in props && props.state.status === "ready") {
		body = (
			<WorkspaceQueueFigures
				workspaceSlug={props.workspaceSlug}
				queue={props.state.queue}
				openReview={props.openReview ?? reviewDrawer}
			/>
		);
	} else if ("asOf" in state) {
		const since = asDate(state.queue.oldestWaitingSince);
		const oldest = since && Math.max(0, (state.asOf.getTime() - since.getTime()) / 1000);
		body = (
			<QueueFigures
				queue={state.queue}
				oldest={oldest}
				longWait={oldest !== undefined && oldest >= QUEUE_WAIT_THRESHOLDS.warningSeconds}
			/>
		);
	}
	return (
		<div role="region" aria-label="The queue" className="flex flex-col gap-3">
			<FigureCaption
				icon={ListOrderedIcon}
				info={
					<InfoTip label="About the queue">
						<InfoLines lines={"workspaceSlug" in props ? QUEUE_INFO : SERVER_QUEUE_INFO} />
					</InfoTip>
				}
			>
				Now
			</FigureCaption>
			{body}
		</div>
	);
}

/**
 * The (i) beside "Now": what each figure counts. It names no figure that no list opens exactly, so
 * neither the pace nor the number of workers.
 */
const QUEUE_INFO: readonly InfoLine[] = [
	{
		term: "Waiting",
		text: "counts reviews that wait for capacity now, a retry included, but not those on hold. The count opens them.",
	},
	{
		term: "Running",
		text: "counts reviews that run now. The count opens them.",
	},
	{
		term: "Continuing",
		text: "marks a waiting review whose earlier attempts finished some of its practices. A slow AI provider can take several attempts. It counts as waiting.",
	},
	{
		term: "On hold for budget",
		text: "counts reviews that wait now because the monthly AI budget is used up or not chosen yet. A hold is red. The count opens them.",
	},
	{
		term: "Oldest wait",
		text: "is how long the first waiting review has waited; from 30 minutes it is marked. It opens that review while the review is among the first in line. It is left out while nothing waits.",
	},
	{
		term: "Since / Waited",
		text: "is how long a review has run or waited. For a review on hold, it counts from its request.",
	},
];

const SERVER_QUEUE_INFO: readonly InfoLine[] = [
	{ term: "Waiting", text: "Operational reviews waiting for capacity, including retries." },
	{ term: "Running", text: "Operational reviews running now." },
	{ term: "On hold for budget", text: "Operational reviews waiting for a model budget." },
	{ term: "Oldest wait", text: "How long the first of the waiting reviews has waited." },
];

function WorkspaceQueueFigures({
	workspaceSlug,
	queue,
	openReview,
}: {
	workspaceSlug: string;
	queue: ReviewQueue;
	openReview: typeof reviewDrawer;
}) {
	const total = queueTotal(queue);
	const rows = queue.head.slice(0, QUEUE_ROWS);
	const oldest = oldestWaitSeconds(queue);
	const longest = longestWaiting(queue);
	return (
		<>
			<QueueFigures
				queue={queue}
				workspaceSlug={workspaceSlug}
				oldest={oldest}
				longWait={waitsLong(queue)}
				oldestLink={longest && openReview(longest.reviewId)}
			/>
			{rows.length > 0 && <QueueTable queue={queue} rows={rows} openReview={openReview} />}
			{total > rows.length && (
				<p className="text-sm">
					<InlineLink
						tone="count"
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{ list: "reviews", search: { status: ["RUNNING", "QUEUED"] } }}
							/>
						}
					>
						See all
					</InlineLink>
				</p>
			)}
		</>
	);
}

function QueueFigures({
	queue,
	workspaceSlug,
	oldest,
	longWait,
	oldestLink,
}: {
	queue: ServerActivityQueue;
	workspaceSlug?: string;
	oldest: number | undefined;
	longWait: boolean;
	oldestLink?: ReactElement;
}) {
	const withheld = FEWER_THAN_SMALLEST;
	const figures: CardFigure[] = [
		{
			key: "waiting",
			term: "waiting",
			value: queue.waiting ?? withheld,
			none: queue.waiting === 0,
			link: queueLink(workspaceSlug, "WAITING", queue.waiting),
		},
		{
			key: "running",
			term: "running",
			value: queue.running ?? withheld,
			none: queue.running === 0,
			link: queueLink(workspaceSlug, "RUNNING", queue.running),
		},
		{
			key: "held",
			term: "on hold for budget",
			value: (
				<QueueHold show={(queue.heldForBudget ?? 0) > 0} broken>
					{queue.heldForBudget ?? withheld}
				</QueueHold>
			),
			none: queue.heldForBudget === 0,
			// The link takes its name from its content, the hold's hidden "Needs a look" included.
			link: queueLink(workspaceSlug, "HELD", queue.heldForBudget),
		},
	];
	// While nothing waits there is no oldest wait to tell: "0 waiting" says it already.
	if (oldest !== undefined) {
		figures.push({
			key: "oldest",
			term: "oldest wait",
			value: <QueueHold show={longWait}>{durationText(oldest)}</QueueHold>,
			// It counts no rows but times one review: the whole figure opens that review, so it reads
			// as the other figures that open something. Not among the head, it opens nothing.
			link:
				oldestLink === undefined
					? undefined
					: {
							render: oldestLink,
							// The name says the figure too: the link's own name hides the hold's words.
							label: `${durationText(oldest)} oldest wait${longWait ? ", needs a look" : ""}: open that review`,
						},
		});
	}
	return (
		<>
			<FigureRow label="Queue now" figures={figures} />
			{queue.waiting === 0 && queue.running === 0 && queue.heldForBudget === 0 && (
				<p className={OVERVIEW_TYPE.empty}>Nothing waits or runs.</p>
			)}
		</>
	);
}

/**
 * A figure of the queue as the link to the Reviews table filtered to the same queue state, with no
 * days: the queue is now. The list keeps the reviews whose job the figure counts, so it shows as
 * many rows as the figure says. Nothing of it opens nothing.
 */
function queueLink(
	workspaceSlug: string | undefined,
	queueState: QueueState,
	count: number | null,
): CardFigure["link"] {
	if (workspaceSlug === undefined || count === null || count === 0) {
		return undefined;
	}
	return {
		render: (
			<ReviewListLink
				workspaceSlug={workspaceSlug}
				destination={{ list: "reviews", search: { queueState } }}
			/>
		),
	};
}

/**
 * The review the oldest wait belongs to: the first waiting review of the queue's head whose wait
 * began then; undefined when it is not among the head.
 */
function longestWaiting(queue: ReviewQueue): ReviewQueueItem | undefined {
	const since = queue.oldestWaitingSince?.getTime();
	return queue.head.find(
		(candidate) => queueItemState(candidate) === "waiting" && candidate.since.getTime() === since,
	);
}

/**
 * A figure that needs a look: the mark and weight, and the same said in words to a screen reader,
 * which hears neither. By the overview's colour rule (`review-attention-thresholds.ts`), only a
 * broken figure, reviews held for budget, is red; a long wait is advice, in the text's colour.
 */
function QueueHold({
	show,
	broken = false,
	children,
}: {
	show: boolean;
	/** Nothing runs until an admin acts: the mark is red. */
	broken?: boolean;
	children: ReactNode;
}) {
	if (!show) {
		return <span>{children}</span>;
	}
	return (
		<span className={cn("font-semibold", broken && statusToneClass("destructive"))}>
			<span className="sr-only">Needs a look:</span>{" "}
			<TriangleAlertIcon aria-hidden className="mr-1 inline size-3.5 align-[-0.125em]" />
			{children}
		</span>
	);
}

/** The heads of the queue's table, small and muted, so the rows carry the eye. */
const QUEUE_HEAD = cn("h-auto px-0 pb-1", OVERVIEW_TYPE.caption);
const QUEUE_CELL = "px-0 py-0.5";

/**
 * The first reviews in line as a small table: the work, which opens the review, the state and how
 * long it has run or waited. It names no developer (ADR 0125). Each column lines up down the rows;
 * the work takes what room is left and truncates first, so the time is never cut off. A held
 * review's time runs from its request, since its hold points at the next check of the cap.
 */
function QueueTable({
	queue,
	rows,
	openReview,
}: {
	queue: ReviewQueue;
	rows: readonly ReviewQueueItem[];
	openReview: typeof reviewDrawer;
}) {
	return (
		<Table aria-label="First in the queue">
			<TableHeader>
				<TableRow variant="static">
					<TableHead scope="col" className={cn(QUEUE_HEAD, "w-full pr-4")}>
						Work
					</TableHead>
					<TableHead scope="col" className={cn(QUEUE_HEAD, "pr-4")}>
						State
					</TableHead>
					<TableHead scope="col" className={cn(QUEUE_HEAD, "text-right")}>
						Since / Waited
					</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody>
				{rows.map((item) => (
					<QueueRow key={item.jobId} queue={queue} item={item} openReview={openReview} />
				))}
			</TableBody>
		</Table>
	);
}

function QueueRow({
	queue,
	item,
	openReview,
}: {
	queue: ReviewQueue;
	item: ReviewQueueItem;
	openReview: typeof reviewDrawer;
}) {
	const state = queueItemState(item);
	// A review between attempts waits like any other, but it moved on: saying only "Waiting" reads as stuck.
	const def =
		state === "waiting" && item.progress?.continuing === true
			? { ...REVIEW_CONTINUING_DEF, short: REVIEW_CONTINUING_DEF.label }
			: QUEUE_ITEM_DEFS[state];
	const progress = reviewProgressWords(item.progress);
	const Icon = itemKindIcon(item.item.kind);
	const name = itemName(item.item);
	const title = item.item.title ?? item.item.label;
	const StateIcon = def.icon;
	return (
		<TableRow variant="static" divider="none">
			{/* The work wraps within its column so the state and time stay visible. */}
			<TableCell className={cn(QUEUE_CELL, "max-w-0 pr-4")}>
				<InlineLink
					tone="action"
					className="max-w-full items-start text-start"
					title={title}
					render={openReview(item.reviewId)}
				>
					<Icon className="size-3.5 shrink-0" aria-hidden />
					<span className="min-w-0 wrap-anywhere whitespace-normal">
						<span>{name}</span>
						{name !== title && (
							<>
								<span className="hidden sm:inline"> · </span>
								<span className="block sm:inline">{title}</span>
							</>
						)}
					</span>
				</InlineLink>
			</TableCell>
			<TableCell className={cn(QUEUE_CELL, "pr-4", OVERVIEW_TYPE.label)}>
				<span
					className="inline-flex items-center gap-1.5"
					title={progress === undefined ? def.label : `${def.label}: ${progress}`}
				>
					<StateIcon
						aria-hidden
						className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))}
					/>
					{def.short}
					{progress !== undefined && (
						<span className="text-muted-foreground tabular-nums">
							{`· ${item.progress?.practicesEnded ?? 0} of ${item.progress?.practicesTotal ?? 0}`}
							{/* The title is not read on touch or by every screen reader, so the noun is in the text. */}
							<span className="sr-only"> practices finished</span>
						</span>
					)}
				</span>
			</TableCell>
			<TableCell numeric className={cn(QUEUE_CELL, OVERVIEW_TYPE.label)}>
				{durationText(secondsUntilRead(queue, item.since))}
			</TableCell>
		</TableRow>
	);
}
