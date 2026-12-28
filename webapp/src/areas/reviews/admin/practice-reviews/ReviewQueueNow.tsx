import { ListOrderedIcon, TriangleAlertIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import type { ReviewQueue, ReviewQueueItem } from "@/api/types.gen";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { statusToneClass } from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { durationText } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { WorkspaceRunRow } from "./WorkspaceRunRow";

import { type CardFigure, FigureCaption, FigureRow } from "./CardFigures";
import { OVERVIEW_TYPE } from "./overview-type-scale";
import { reviewLevel } from "./review-levels";
import {
	oldestWaitSeconds,
	QUEUE_ROWS,
	type QueueState,
	queueItemState,
	queueTotal,
	waitsLong,
} from "./review-queue";
import { ReviewListLink } from "./ReviewListLink";

/** The queue as it stands now, read apart from the range: it is the same whatever the range. */
export type ReviewQueueState = PanelState<{ queue: ReviewQueue }>;

export interface ReviewQueueNowProps {
	workspaceSlug: string;
	state: ReviewQueueState;
	embedded?: boolean;
	openReview?: (reviewId: string) => ReactElement;
}

const reviewDrawer = (reviewId: string) => <DetailStackLink entry={reviewLevel(reviewId)} single />;

export function ReviewQueueNow({
	workspaceSlug,
	state,
	openReview = reviewDrawer,
	embedded = false,
}: ReviewQueueNowProps) {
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
	} else {
		body = (
			<QueueFigures workspaceSlug={workspaceSlug} queue={state.queue} openReview={openReview} />
		);
	}
	return (
		<div
			role="region"
			aria-label="The queue"
			className={cn(
				"flex gap-3",
				state.status === "ready" && queueTotal(state.queue) === 0
					? "flex-wrap items-center"
					: "flex-col",
			)}
		>
			{!embedded && (
				<FigureCaption
					icon={ListOrderedIcon}
					info={
						<InfoTip label="About the queue">
							Open a count to see the matching reviews. Open work to inspect a run.
						</InfoTip>
					}
				>
					Now
				</FigureCaption>
			)}
			{body}
		</div>
	);
}

function QueueFigures({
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
	const figures: CardFigure[] = [
		{
			key: "waiting",
			term: "waiting",
			value: queue.waiting,
			none: queue.waiting === 0,
			link: queueLink(workspaceSlug, "WAITING", queue.waiting),
		},
		{
			key: "running",
			term: "running",
			value: queue.running,
			none: queue.running === 0,
			link: queueLink(workspaceSlug, "RUNNING", queue.running),
		},
		{
			key: "held",
			term: "on hold for budget",
			value: (
				<QueueHold show={queue.heldForBudget > 0} broken>
					{queue.heldForBudget}
				</QueueHold>
			),
			none: queue.heldForBudget === 0,
			// The link takes its name from its content, the hold's hidden "Needs a look" included.
			link: queueLink(workspaceSlug, "HELD", queue.heldForBudget),
		},
	];
	// While nothing waits there is no oldest wait to tell: "0 waiting" says it already.
	if (oldest !== undefined) {
		const longest = longestWaiting(queue);
		figures.push({
			key: "oldest",
			term: "oldest wait",
			value: <QueueHold show={waitsLong(queue)}>{durationText(oldest)}</QueueHold>,
			// It counts no rows but times one review: the whole figure opens that review, so it reads
			// as the other figures that open something. Not among the head, it opens nothing.
			link:
				longest === undefined
					? undefined
					: {
							render: openReview(longest.reviewId),
							// The name says the figure too: the link's own name hides the hold's words.
							label: `${durationText(oldest)} oldest wait${waitsLong(queue) ? ", needs a look" : ""}: open that review`,
						},
		});
	}
	return (
		<>
			{total > 0 && (
				<FigureRow label="Queue now" figures={figures.filter((figure) => figure.none !== true)} />
			)}
			{total === 0 && <p className={OVERVIEW_TYPE.empty}>Nothing waits or runs.</p>}
			{rows.length > 0 && <QueueTable queue={queue} rows={rows} openReview={openReview} />}
			{total > rows.length && (
				<p className="text-sm">
					<InlineLink
						tone="count"
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								// The queue's statuses, by review and not by job, so the link names no count: the
								// list need not hold as many reviews as the figures above add up to.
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

/**
 * A figure of the queue as the link to the Reviews table filtered to the same queue state, with no
 * days: the queue is now. The list keeps the reviews whose job the figure counts, so it shows as
 * many rows as the figure says. Nothing of it opens nothing.
 */
function queueLink(
	workspaceSlug: string,
	queueState: QueueState,
	count: number,
): CardFigure["link"] {
	if (count === 0) {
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

/**
 * The first reviews in line as a small table: the work, which opens the review, the state and how
 * long it has run or waited.  Each column lines up down the rows;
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
						Elapsed
					</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody>
				{rows.map((item) => (
					<WorkspaceRunRow key={item.jobId} queue={queue} item={item} openReview={openReview} />
				))}
			</TableBody>
		</Table>
	);
}
