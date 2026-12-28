import { useInfiniteQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { listReviewFeedbackInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { FeedbackListPage } from "@/areas/reviews/admin/practice-reviews/FeedbackListPage";
import { carriedScope, readScope } from "@/areas/reviews/admin/practice-reviews/review-scope";
import {
	feedbackQuery,
	type FeedbackSearch,
	REVIEW_PAGE_SIZE,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import { useReviewScopeSources } from "@/areas/reviews/hooks/use-review-scope-sources";
import { useReviewTabCounts } from "@/areas/reviews/hooks/use-review-tab-counts";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { Section } from "@/components/patterns/page/Section";
import { Field, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { isKnownItemKind, itemKindLabel } from "@/lib/item-kinds";
import { formatNumber } from "@/lib/numbers";
import { useSearchState } from "@/lib/search-params";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function FeedbackHistory({
	workspaceSlug,
	search,
	kinds,
}: {
	workspaceSlug: string;
	search: FeedbackSearch;
	kinds: string[];
}) {
	const setSearch = useSearchState();
	const scope = readScope(search);
	const isPrivateDestination =
		search.destination?.includes("PRACTICE_PAGE") === true &&
		!search.destination.includes("ON_WORK");

	const counts = useReviewTabCounts(workspaceSlug, scope);
	const options = listReviewFeedbackInfiniteOptions({
		path: { workspaceSlug },
		query: feedbackQuery(search, REVIEW_PAGE_SIZE),
	});
	const feedback = useInfiniteQuery({ ...options, ...offsetPageParams });
	const paused = usePausedNextPage(options.queryKey, feedback.fetchStatus);
	useQueryReadRefusal(options.queryKey, feedback.isError, feedback.error);
	const { groups, practices } = useReviewScopeSources(workspaceSlug);
	const record = useScopeRecordFilter(workspaceSlug, search);

	return (
		<Section id="feedback-history" title="Feedback history">
			<p className="text-sm">
				<InlineLink
					render={
						<Link
							to="/w/$workspaceSlug/admin/practices/reviews"
							params={{ workspaceSlug }}
							search={carriedScope(search)}
						/>
					}
				>
					Reviews behind this feedback
					{counts.reviews === undefined ? "" : ` (${formatNumber(counts.reviews)})`}
				</InlineLink>
			</p>
			{isPrivateDestination && (
				<p className="text-sm text-muted-foreground">
					<InlineLink href="#private-delivery">See the counts for private feedback</InlineLink>
				</p>
			)}
			{kinds.length > 1 && (
				<Field orientation="horizontal" className="w-auto flex-wrap">
					<FieldLabel>Work kind</FieldLabel>
					<Select
						items={[
							{ value: "all", label: "All work" },
							...kinds.map((kind) => ({ value: kind, label: itemKindLabel(kind, 2) })),
						]}
						value={search.itemKind ?? "all"}
						onValueChange={(kind) => {
							void setSearch(
								(previous) => ({ ...previous, itemKind: isKnownItemKind(kind) ? kind : undefined }),
								{ replace: true },
							);
						}}
					>
						<SelectTrigger>
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-label="Work kind" />
					</Select>
				</Field>
			)}
			<FeedbackListPage
				record={record}
				search={search}
				onSearchChange={(patch) => {
					void setSearch((previous) => ({ ...previous, ...patch }), { replace: true });
				}}
				feedback={pagedListState(feedback, (row) => row.id, paused)}
				groups={groups}
				practices={practices}
			/>
		</Section>
	);
}
