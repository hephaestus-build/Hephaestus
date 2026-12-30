import { ActivityIcon, CrosshairIcon, PlayIcon } from "lucide-react";
import type { ReactElement } from "react";
import type { RecordTableColumn } from "@/areas/reviews/practice-trace/RecordTable";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { isAvailableReference } from "@/lib/item-reference";

import { cn } from "cn";

import type { ItemRef, ProfileReview, ReviewResultCounts } from "@/api/types.gen";
import { OUTCOME_COUNT_KEYS, type ReviewSaw } from "@/areas/reviews/practice-trace/review-saw";
import { ReviewOriginTag } from "@/areas/reviews/practice-trace/review-tags";
import {
	ReviewDayTable,
	ReviewDayTableSkeleton,
	ReviewItemCell,
	ReviewSawCell,
} from "@/areas/reviews/practice-trace/ReviewDayTable";
import { OPEN_ROW_BAR, PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import { LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { REVIEWS_OF_YOUR_WORK } from "@/components/practice-vocabulary/practice-profile-address";
import {
	shownReviewStatusDef,
	OWN_REVIEW_STATUS_DEFS,
} from "@/components/practice-vocabulary/review-status-defs";
import { ReviewStatusBadge } from "@/components/practice-vocabulary/ReviewStatusBadge";
import { Button } from "@/components/ui/button";
import { TableCell } from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { useNow } from "@/hooks/use-now";
import { ItemScope } from "@/integrations/items/ItemReference";
import { describeText, referenceScope } from "@/integrations/items/ladder";
import { formatDayTime, formatTime } from "@/lib/dates";

export interface ReviewsTableProps {
	reviews: ProfileReview[];
	/**
	 * Whether a filter narrows the list: the newest row is then not the latest review, and an empty
	 * list says nothing about whether any review exists.
	 */
	filtered: boolean;
	workspaceSlug: string;
	openReviewId?: string;
	onReviewNow?: (itemId: string) => void;
	requesting?: string;
	/** Whether the next page of reviews is on its way: placeholder rows then continue the table. */
	isLoadingMore?: boolean;
	/** The work whose reviews the list is narrowed to, by its id; its rows show Track pressed. */
	trackedItemId?: string;
	/**
	 * Narrows the list to every review of one work, or lets go of it; without it no row offers
	 * Track. A row offers it when its work has more than one review.
	 */
	onTrack?: (item: ItemRef | undefined) => void;
}

const COLUMNS: readonly RecordTableColumn[] = [
	{ label: "What it saw" },
	{ label: "Actions", srOnly: true, className: "w-0" },
	{ label: "Open", srOnly: true, className: "w-40" },
];

/** The moment a review is listed at: when it finished, or when it was asked for while it runs. */
const reviewedAt = ({ review }: ProfileReview): Date => review.completedAt ?? review.createdAt;

function sawOf({ review, results }: ProfileReview): ReviewSaw {
	const counts: ReviewResultCounts = { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 };
	for (const { outcome } of results) {
		counts[OUTCOME_COUNT_KEYS[outcome]] += 1;
	}
	return { status: review.status, results: counts };
}

export function ReviewsTable({
	reviews,
	filtered,
	workspaceSlug,
	openReviewId,
	onReviewNow,
	requesting,
	isLoadingMore = false,
	trackedItemId,
	onTrack,
}: ReviewsTableProps) {
	// The newest row of a narrowed list is only the newest of what the filter kept.
	const latestId = filtered ? undefined : reviews[0]?.review.id;
	const references = reviews.map(({ review }) => review.item.reference);
	const scope = referenceScope(references);
	// Track narrows to a work's runs, so only a work with more than one review offers it.
	const trackable = (entry: ProfileReview) =>
		entry.totalOnWork > 1 || entry.review.item.id === trackedItemId;

	const offersRequest =
		onReviewNow !== undefined && reviews.some((entry) => canRequestAgain(entry));
	const offersTrack = onTrack !== undefined && reviews.some(trackable);

	return (
		<ItemScope items={references}>
			{(offersRequest || offersTrack) && (
				<RowActionsLegend request={offersRequest} track={offersTrack} />
			)}
			<ReviewDayTable
				aria-label={REVIEWS_OF_YOUR_WORK}
				columns={COLUMNS}
				reviews={reviews}
				dateOf={reviewedAt}
				reviewKey={(entry) => entry.review.id}
				loadingMore={isLoadingMore ? LOADING_MORE_ROWS : undefined}
				renderRow={(entry) => (
					<ReviewRow
						entry={entry}
						isLatest={entry.review.id === latestId}
						open={entry.review.id === openReviewId}
						workspaceSlug={workspaceSlug}
						request={
							onReviewNow && canRequestAgain(entry)
								? {
										pending: requesting === entry.review.item.id,
										onRequest: () => onReviewNow(entry.review.item.id),
									}
								: undefined
						}
						workName={describeText(entry.review.item.reference, "short", undefined, scope)}
						track={
							onTrack !== undefined && trackable(entry)
								? {
										pressed: entry.review.item.id === trackedItemId,
										onPressedChange: (pressed) => onTrack(pressed ? entry.review.item : undefined),
									}
								: undefined
						}
					/>
				)}
				empty={
					filtered ? (
						<div className="space-y-1 text-sm text-muted-foreground">
							<p>No reviews match your filters.</p>
							<p>Only reviews that recorded something about your work appear here.</p>
						</div>
					) : (
						<EmptyState
							variant="plain"
							icon={<ActivityIcon />}
							title="No reviews of your work yet"
							description="A review appears here as soon as it records an observation about your work."
						/>
					)
				}
			/>
		</ItemScope>
	);
}

/** Whether a row is its work's latest review, by the server's count of every review of the work. */
const isLatestOnWork = (entry: ProfileReview) => entry.positionOnWork === entry.totalOnWork;

function canRequestAgain(entry: ProfileReview) {
	return (
		entry.review.kind === "ITEM" &&
		isLatestOnWork(entry) &&
		isAvailableReference(entry.review.item.reference)
	);
}

/**
 * One quiet line over the table that says what each row button does, led by the button's icon:
 * the buttons carry only their icons, and a hover or focus on one names it again.
 */
function RowActionsLegend({ request, track }: { request: boolean; track: boolean }) {
	return (
		<p className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-muted-foreground">
			{request && (
				<span className="inline-flex items-center gap-1.5">
					<PlayIcon aria-hidden className="size-3.5 shrink-0 text-foreground" />
					<span>
						<span className="font-medium text-foreground">{REQUEST_AGAIN}</span> of the work, from
						its latest review
					</span>
				</span>
			)}
			{track && (
				<span className="inline-flex items-center gap-1.5">
					<CrosshairIcon aria-hidden className="size-3.5 shrink-0 text-foreground" />
					<span>
						<span className="font-medium text-foreground">{TRACK_LABEL}</span>: show only its
						reviews
					</span>
				</span>
			)}
		</p>
	);
}

interface ReviewRowProps {
	entry: ProfileReview;
	isLatest: boolean;
	open: boolean;
	workspaceSlug: string;
	request?: { pending: boolean; onRequest: () => void };
	/** The work as the row's buttons name it, unique among the works on the page. */
	workName: string;
	/** The row's Track toggle, where its work has other reviews to narrow to. */
	track?: { pressed: boolean; onPressedChange: (pressed: boolean) => void };
}

function ReviewRow({
	entry,
	isLatest,
	open,
	workspaceSlug,
	request,
	workName,
	track,
}: ReviewRowProps) {
	const { review } = entry;
	const { item } = review;
	const at = reviewedAt(entry);
	const today = new Date(useNow());
	const run =
		entry.totalOnWork > 1
			? `review ${entry.positionOnWork} of ${entry.totalOnWork}`
			: formatDayTime(at, today);

	return (
		<PracticeTableRow
			open={open}
			// The latest review stands framed in the accent, as a card's next step does, and says so in
			// its corner: no tag among the work's own.
			data-latest={isLatest || undefined}
			variant={isLatest ? "highlighted" : "default"}
			className="[&>td]:align-middle!"
			link={{
				// The review level is the list of every practice the review reached, so the link says so.
				text: OPEN_REVIEW_TEXT,
				name: `for ${workName}, ${formatDayTime(at, today)}`,
				render: <ReviewLink workspaceSlug={workspaceSlug} reviewId={review.id} />,
			}}
		>
			{/* The status over the time it was reached at, as the workspace admin's list labels it, with
			    its sentence: one column for when and how the review ended. */}
			<TableCell className={cn(OPEN_ROW_BAR, "align-top whitespace-nowrap")}>
				{isLatest && (
					<span data-row-label="" className={LATEST_LABEL}>
						{LATEST_REVIEW}
					</span>
				)}
				<span className="flex min-w-0 flex-col items-start gap-1.5">
					<ReviewStatusBadge
						def={shownReviewStatusDef(
							OWN_REVIEW_STATUS_DEFS,
							review.status,
							null,
							review.feedbackAfterReview,
						)}
					/>
					<time dateTime={at.toISOString()} className="font-semibold">
						{formatTime(at)}
					</time>
				</span>
			</TableCell>
			{/* The sequence on the work and "Requested" share one line under the work. */}
			<ReviewItemCell
				item={item}
				position={entry.positionOnWork}
				total={entry.totalOnWork}
				tags={review.origin !== "EVENT" && <ReviewOriginTag origin={review.origin} />}
			/>
			<ReviewSawCell saw={sawOf(entry)} />
			<TableCell className="align-top whitespace-normal">
				{/* Icon buttons side by side, Request first so it stands at one place in every row that
				    offers it; each names itself on hover and focus, and the line over the table says
				    what both do. */}
				<span className="inline-flex items-center gap-2">
					{request && (
						<RowActionTip label={request.pending ? "Requesting review…" : REQUEST_AGAIN}>
							<Button
								variant="action"
								pending={request.pending}
								type="button"
								size="icon"
								onClick={request.onRequest}
								aria-label={`${request.pending ? "Requesting review…" : REQUEST_AGAIN}: ${workName}`}
							>
								<PlayIcon aria-hidden />
							</Button>
						</RowActionTip>
					)}
					{track !== undefined && (
						// The admin lists' Track, the crosshair that narrows the list to this work, drawn as
						// the button beside it is; pressed, it keeps the fill.
						<RowActionTip label={track.pressed ? "Stop tracking this work" : TRACK_LABEL}>
							<Toggle
								variant="action"
								size="icon"

								aria-label={`${TRACK_LABEL}: ${workName}, ${run}`}
								pressed={track.pressed}
								onPressedChange={track.onPressedChange}
							>
								<CrosshairIcon aria-hidden />
							</Toggle>
						</RowActionTip>
					)}
				</span>
			</TableCell>
		</PracticeTableRow>
	);
}

/** A row button's name on hover and focus, as the button carries only its icon. */
function RowActionTip({ label, children }: { label: string; children: ReactElement }) {
	return (
		<Tooltip>
			<TooltipTrigger render={children} />
			<TooltipContent>{label}</TooltipContent>
		</Tooltip>
	);
}

/**
 * Every row is a review of its work, so asking from a row asks for another one: the words say so.
 */
const REQUEST_AGAIN = "Request another review";

/** The words on a row's own link, which opens the review's level. */
export const OPEN_REVIEW_TEXT = "See the reviewed practices";

/** The words in the latest review's corner. */
export const LATEST_REVIEW = "Latest review";

/** "Latest review", small in the row's top left corner, over the time cell's own content. */
const LATEST_LABEL =
	"absolute top-1.5 left-2 text-xs leading-none font-medium text-highlight @max-2xl:-top-5.5";

/** The words on a row's Track toggle. */
export const TRACK_LABEL = "Track this work";

export function ReviewsTableSkeleton({ rows }: { rows: number }) {
	return <ReviewDayTableSkeleton aria-label={REVIEWS_OF_YOUR_WORK} columns={COLUMNS} rows={rows} />;
}
