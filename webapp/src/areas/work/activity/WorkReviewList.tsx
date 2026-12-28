import type { ReactElement } from "react";
import type { ReviewedWork } from "@/api/types.gen";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { OWN_REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemGroup,
	ItemTitle,
	ItemActions,
	ItemMedia,
	ItemContent,
	ItemDescription,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDateTime } from "@/lib/dates";
import { itemKindIcon, itemName } from "@/lib/item-kinds";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

interface WorkReviewListProps {
	state: PanelState<{ reviews: readonly ReviewedWork[] }>;
	staff?: boolean;
	context?: ReactElement;
	reviewLink: (review: ReviewedWork) => ReactElement;
	history?: (review: ReviewedWork) => ReactElement;
	feedbackLink: (review: ReviewedWork, id: string) => ReactElement;
	allReviews?: ReactElement;
	more?: { pending: boolean; load: () => void };
}

function workTitle({ item, itemId }: ReviewedWork) {
	if (!item) {
		return "Unavailable work";
	}
	if (item.title != null) {
		return item.title;
	}
	if (item.container != null) {
		return `${item.container} ${item.label}`;
	}
	return item.label.length > 0 ? item.label : `Work ${itemId}`;
}

export function WorkReviewList({
	state,
	staff = false,
	context,
	reviewLink,
	history,
	feedbackLink,
	allReviews,
	more,
}: WorkReviewListProps) {
	return (
		<Section
			title="Hephaestus reviews"
			actions={
				allReviews && (
					<InlineLink tone="prose" render={allReviews}>
						All reviews
					</InlineLink>
				)
			}
		>
			{context}
			{state.status === "loading" && (
				<div aria-busy="true" className="space-y-3">
					<Skeleton className="h-16" />
					<Skeleton className="h-16" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title={staff ? "Couldn’t load reviews" : "Couldn’t load your reviews"}
					{...state}
				/>
			)}
			{state.status === "ready" &&
				(state.reviews.length === 0 ? (
					<p className="text-sm text-muted-foreground">
						{staff ? "No reviews to show" : "No reviews of your work yet"}
					</p>
				) : (
					<ItemGroup render={<ul />} variant="outline">
						{state.reviews.map((review) => {
							const { results, createdAt, feedback, attempts, item } = review;
							const Icon = itemKindIcon(item?.kind);
							return (
								<Item
									render={<li />}
									key={review.itemId}
									variant="row"
									size="sm"
									className="items-start"
								>
									<ItemMedia className="mt-0.5 text-muted-foreground">
										<Icon size={16} aria-hidden />
									</ItemMedia>
									<ItemContent className="min-w-0 basis-56 gap-1">
										<ItemTitle>
											<InlineLink render={reviewLink(review)}>{workTitle(review)}</InlineLink>
										</ItemTitle>
										<ItemDescription className="text-xs">
											<MetaRow
												captions={[
													item && itemName(item),
													item?.title == null ? undefined : item.container,
													<time key="at" dateTime={createdAt.toISOString()}>
														{formatDateTime(createdAt)}
													</time>,
												]}
											/>
										</ItemDescription>
										{results.length > 0 && (
											<Collapsible>
												<div className="grid max-w-xl items-center gap-x-4 sm:grid-cols-[7rem_1fr]">
													<CollapsibleSummary>
														{formatNumber(results.length)}{" "}
														{results.length === 1 ? "result" : "results"}
													</CollapsibleSummary>
													<OutcomeStrip
														label="Practice outcomes"
														slots={Object.entries(OUTCOME_DEFS).map(([key, def]) => ({
															key,
															def,
															count: results.filter((result) => result.outcome === key).length,
														}))}
													/>
												</div>
												<CollapsibleContent>
													<ul
														className="my-2 divide-y rounded-lg border px-3"
														aria-label="Practices in this review"
													>
														{results.map((result) => (
															<li
																key={result.id}
																className="flex flex-wrap items-baseline justify-between gap-2 py-2 text-sm"
															>
																<span>{result.practice ?? "Practice unavailable"}</span>
																<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
															</li>
														))}
													</ul>
												</CollapsibleContent>
											</Collapsible>
										)}
										{feedback.length > 0 && (
											<ul className="space-y-1 text-xs" aria-label="Delivered feedback">
												{feedback.map((note) => (
													<li key={note.id} className="flex flex-wrap gap-x-3 gap-y-1">
														{note.destination === "CONVERSATION" ? (
															<span>Feedback in conversation</span>
														) : (
															<InlineLink render={feedbackLink(review, note.id)}>
																Feedback{" "}
																{definitionFor(
																	FEEDBACK_DESTINATION_DEFS,
																	note.destination,
																).label.toLowerCase()}
															</InlineLink>
														)}
														<time
															dateTime={note.deliveredAt.toISOString()}
															className="text-muted-foreground"
														>
															{formatDateTime(note.deliveredAt)}
														</time>
													</li>
												))}
											</ul>
										)}
										{attempts > 1 && history && (
											<Collapsible>
												<CollapsibleSummary>{formatNumber(attempts)} reviews</CollapsibleSummary>
												<CollapsibleContent>{history(review)}</CollapsibleContent>
											</Collapsible>
										)}
									</ItemContent>
									<ItemActions>
										<StatusBadge def={definitionFor(OWN_REVIEW_STATUS_DEFS, review.status)} />
									</ItemActions>
								</Item>
							);
						})}
					</ItemGroup>
				))}
			{more && (
				<Button variant="outline" pending={more.pending} onClick={more.load}>
					Show more work
				</Button>
			)}
		</Section>
	);
}

export function WorkReviewsPage({ children }: { children: ReactElement }) {
	return (
		<PageLayout width="reading">
			<PageHeader title="Work" />
			{children}
		</PageLayout>
	);
}

export function ReviewAttempts({
	state,
	reviewLink,
	more,
}: Pick<WorkReviewListProps, "state" | "reviewLink" | "more">) {
	if (state.status === "loading") {
		return <Skeleton className="h-10 w-full" role="status" aria-label="Loading reviews…" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="Couldn’t load reviews" {...state} />;
	}
	return (
		<>
			<ul aria-label="Reviews of this work" className="divide-y border-l pl-3">
				{state.reviews.map((review) => (
					<li className="flex flex-wrap items-center gap-x-3 gap-y-1 py-2" key={review.reviewId}>
						<InlineLink render={reviewLink(review)} tone="prose">
							<time dateTime={review.createdAt.toISOString()}>
								{formatDateTime(review.createdAt)}
							</time>
						</InlineLink>
						<StatusBadge def={definitionFor(OWN_REVIEW_STATUS_DEFS, review.status)} />
						{review.results.length > 0 && (
							<span className="text-xs text-muted-foreground">
								{formatNumber(review.results.length)}{" "}
								{review.results.length === 1 ? "result" : "results"}
							</span>
						)}
					</li>
				))}
			</ul>
			{more && (
				<Button variant="outline" pending={more.pending} onClick={more.load}>
					Show more reviews
				</Button>
			)}
		</>
	);
}
