import { ClipboardList } from "lucide-react";
import type { ReactElement } from "react";

import type { MyReview } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OWN_REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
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
import { formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";

interface Props {
	reviews: PanelState<{ data: { content: MyReview[]; nextCursor?: string } }>;
	earlierPage?: boolean;
	onPage: (after: string | undefined) => void;
	reviewLink: (review: MyReview) => ReactElement;
}

export function MyReviewsPage({ reviews, earlierPage = false, onPage, reviewLink }: Props) {
	return (
		<PageLayout>
			<PageHeader title="Reviews of your work" />
			{reviews.status === "loading" && (
				<div aria-busy="true" className="space-y-2">
					<span className="sr-only">Loading reviews…</span>
					<Skeleton className="h-14 w-full" />
					<Skeleton className="h-14 w-full" />
				</div>
			)}
			{reviews.status === "error" && (
				<QueryErrorAlert {...reviews} title="We could not load your reviews" />
			)}
			{reviews.status === "ready" && (
				<>
					{reviews.data.content.length === 0 ? (
						<EmptyState
							icon={<ClipboardList />}
							title="No reviews yet"
							headingLevel={2}
							description="Your reviews appear here when Hephaestus checks your work."
						/>
					) : (
						<ItemGroup render={<ul />} variant="outline">
							{reviews.data.content.map((row) => (
								<li key={row.reviewId}>
									<Item variant="row">
										<ItemContent>
											<ItemTitle>
												<InlineLink render={reviewLink(row)}>{row.label}</InlineLink>
											</ItemTitle>
											<ItemDescription>
												<time dateTime={row.createdAt.toISOString()}>
													{formatDateTime(row.createdAt)}
												</time>
											</ItemDescription>
										</ItemContent>
										<ItemActions>
											<StatusBadge def={definitionFor(OWN_REVIEW_STATUS_DEFS, row.status)} />
										</ItemActions>
									</Item>
								</li>
							))}
						</ItemGroup>
					)}
					{(earlierPage || reviews.data.nextCursor !== undefined) && (
						<nav aria-label="Review pages" className="flex flex-wrap gap-2">
							{earlierPage && (
								<Button variant="outline" onClick={() => onPage(undefined)}>
									Newest reviews
								</Button>
							)}
							{reviews.data.nextCursor !== undefined && (
								<Button variant="outline" onClick={() => onPage(reviews.data.nextCursor)}>
									Earlier reviews
								</Button>
							)}
						</nav>
					)}
				</>
			)}
		</PageLayout>
	);
}
