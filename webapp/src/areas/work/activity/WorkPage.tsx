import type { ReactElement, ReactNode } from "react";

import { Link } from "@tanstack/react-router";
import type { ProfileReview, ReviewRef, ItemRef } from "@/api/types.gen";
import { WorkIdentity } from "@/components/patterns/content/WorkIdentity";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import {
	countReviewOutcomes,
	outcomeSlots,
} from "@/components/practice-vocabulary/review-outcome-counts";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { formatDayTime } from "@/lib/dates";
import { itemName, reviewedWorkVersion } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";

export interface WorkPageProps {
	state: PanelState<{ item: ItemRef }>;
	back: ReactNode;
	action?: ReactElement;
	metadata?: ReactNode;
	feedback?: ReactNode;
	reviews?: ReactNode;
	history?: ReactNode;
}

export function WorkPage({
	state,
	back,
	action,
	metadata,
	feedback,
	reviews,
	history,
}: WorkPageProps) {
	const item = state.status === "ready" ? state.item : undefined;
	return (
		<PageLayout width="focused">
			<PageHeader
				back={back}
				title={item?.title ?? (item === undefined ? "Work" : itemName(item))}
				description={
					item && (
						<div className="space-y-2">
							<div className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
								{item.url === undefined ? (
									<WorkIdentity item={item} />
								) : (
									<InlineLink href={item.url} external>
										<WorkIdentity item={item} />
									</InlineLink>
								)}
								{item.container !== undefined && (
									<span className="min-w-0 wrap-anywhere">{item.container}</span>
								)}
							</div>
							{metadata}
						</div>
					)
				}
				actions={action}
			/>
			{state.status === "loading" && (
				<div aria-busy="true" className="space-y-2">
					<span className="sr-only">Loading work…</span>
					<Skeleton className="h-14 w-full" />
					<Skeleton className="h-14 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert {...state} title="We could not load the work" />
			)}
			{item !== undefined && feedback !== undefined && (
				<Section title="Your feedback">{feedback}</Section>
			)}
			{item !== undefined && reviews !== undefined && <Section title="Reviews">{reviews}</Section>}
			{history}
		</PageLayout>
	);
}

export function WorkReviews({
	workspaceSlug,
	reviews,
	own,
}: {
	workspaceSlug: string;
	reviews: ReviewRef[];
	own: ProfileReview[];
}) {
	const today = new Date(useNow());
	const profiles = new Map(own.map((entry) => [entry.review.id, entry]));
	return (
		<ItemGroup render={<ul />} variant="outline">
			{reviews.map((review) => {
				const profile = profiles.get(review.id);
				const params = { workspaceSlug, reviewId: review.id };
				const version = reviewedWorkVersion(review.item, review.itemVersion);
				const problems =
					profile?.results.reduce((count, result) => count + result.problems.length, 0) ?? 0;
				const delivered =
					profile?.feedback.filter(({ state }) => state === "DELIVERED").length ?? 0;
				return (
					<li key={review.id}>
						<Item
							variant="row"
							render={
								<Link
									to="/w/$workspaceSlug/reviews/$reviewId"
									params={params}
									search={{ mine: profile === undefined ? undefined : true }}
								/>
							}
						>
							<ItemContent>
								<ItemTitle>
									<time dateTime={review.createdAt.toISOString()}>
										{formatDayTime(review.createdAt, today)}
									</time>
									{version !== undefined && (
										<span className="font-normal text-muted-foreground">Version {version}</span>
									)}
								</ItemTitle>
								<ItemDescription>
									<span className="flex flex-wrap gap-x-3 gap-y-1">
										<span>{definitionFor(REVIEW_ORIGIN_DEFS, review.origin).label}</span>
										{problems > 0 && (
											<span>
												{problems} {problems === 1 ? "problem" : "problems"}
											</span>
										)}
										{delivered > 0 && (
											<span>
												{delivered} {delivered === 1 ? "message delivered" : "messages delivered"}
											</span>
										)}
									</span>
								</ItemDescription>
							</ItemContent>
							<ItemActions>
								<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, review.status)} />
							</ItemActions>
						</Item>
						{profile !== undefined && profile.results.length > 0 && (
							<div className="px-4 py-2">
								<OutcomeStrip
									label="Results by outcome"
									slots={outcomeSlots(countReviewOutcomes(profile.results), (outcome) => (
										<Link
											to="/w/$workspaceSlug/reviews/$reviewId"
											params={params}
											search={{ outcome, mine: true }}
										/>
									))}
								/>
							</div>
						)}
					</li>
				);
			})}
		</ItemGroup>
	);
}
