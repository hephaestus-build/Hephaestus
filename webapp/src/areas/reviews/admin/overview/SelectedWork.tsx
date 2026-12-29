import type { Ref } from "react";
import type { ReviewSummary } from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import type { ReviewsSearch } from "@/areas/reviews/admin/practice-reviews/review-search";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { ReviewStatusBadge } from "@/components/practice-vocabulary/ReviewStatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDayTime } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

/** The newest reviews of the selected days, and how many the days have in all. */
export type SelectedWorkState = PanelState<{ reviews: ReviewSummary[]; total: number }>;

interface SelectedWorkProps {
	workspaceSlug: string;
	/** "Thu 10 Dec" */
	title: string;
	state: SelectedWorkState;
	search: Partial<ReviewsSearch>;
	now: Date;
	ref?: Ref<HTMLElement>;
}

const RESULTS = [
	["MET", "met"],
	["NOT_MET", "notMet"],
	["COULD_NOT_DETERMINE", "couldNotDetermine"],
] as const;

/** The reviews behind the selected days, without leaving the page. */
export function SelectedWork({ workspaceSlug, title, state, search, now, ref }: SelectedWorkProps) {
	return (
		<section ref={ref} aria-label={`Reviews, ${title}`} className="@container grid gap-1 text-sm">
			<div className="flex flex-wrap items-center gap-x-3">
				<h3 className="font-semibold">{title}</h3>
				{state.status === "ready" && state.total > state.reviews.length && (
					<span className="text-xs text-muted-foreground">
						Newest {state.reviews.length} of {formatNumber(state.total)} reviews
					</span>
				)}
				{state.status === "ready" && state.total > 0 && (
					<InlineLink
						tone="prose"
						size="xs"
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{ list: "reviews", search }}
							/>
						}
					>
						Open in Reviews
					</InlineLink>
				)}
			</div>
			{state.status === "loading" && (
				<Skeleton className="h-24 w-full" role="status" aria-label="Loading reviews…" />
			)}
			{state.status === "error" && (
				<QueryErrorAlert title="We could not load these reviews" {...state} />
			)}
			{state.status === "ready" && state.total === 0 && (
				<p className="py-2 text-muted-foreground">No reviews in this selection</p>
			)}
			{state.status === "ready" && state.total > 0 && (
				<ul className="divide-y">
					{state.reviews.map((review) => {
						const { item, results } = review;
						const Icon = reviewedWorkIcon(item.kind, item.provider ?? undefined);
						const name = item.title ?? item.label;
						return (
							<li
								key={review.id}
								className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 gap-y-1 py-2 tabular-nums @2xl:grid-cols-[minmax(0,1fr)_20rem_6rem_9rem]"
							>
								<InlineLink
									tone="action"
									title={itemName(item)}
									render={<DetailStackLink entry={reviewLevel(review.id)} single />}
								>
									<Icon aria-hidden className="size-4 shrink-0" />
									<span className="min-w-0 whitespace-normal @2xl:truncate">
										{name}
										{name !== item.label && item.kind.startsWith("scm.") && (
											<span className="font-normal text-muted-foreground"> {item.label}</span>
										)}
									</span>
								</InlineLink>
								<span className="col-start-1 flex flex-wrap items-center gap-x-3 text-xs text-muted-foreground @2xl:col-start-auto">
									{review.stopReason != null && (
										<span>{reviewStopReasonSentence(review.stopReason)}</span>
									)}
									{RESULTS.map(([outcome, key]) => {
										const def = definitionFor(OUTCOME_DEFS, outcome);
										const count = results?.[key] ?? 0;
										return (
											count > 0 && (
												<span key={key} className="inline-flex items-center gap-1">
													<def.icon aria-hidden className="size-3.5" />
													{count} {def.label.toLowerCase()}
												</span>
											)
										);
									})}
								</span>
								<span className="col-start-2 row-start-1 justify-self-end @2xl:col-start-auto @2xl:row-start-auto @2xl:justify-self-start">
									{review.status !== "COMPLETE" && (
										<ReviewStatusBadge def={definitionFor(REVIEW_STATUS_DEFS, review.status)} />
									)}
								</span>
								<time
									dateTime={review.createdAt.toISOString()}
									className="text-right text-xs whitespace-nowrap text-muted-foreground"
								>
									{formatDayTime(review.createdAt, now)}
								</time>
							</li>
						);
					})}
				</ul>
			)}
		</section>
	);
}
