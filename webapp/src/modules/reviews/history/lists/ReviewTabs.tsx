import { Link } from "@tanstack/react-router";

import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { entryLabel, type PageId } from "@/domain/navigation/navigation-labels";
import { formatCompactNumber, formatNumber } from "@/lib/numbers";
import { reviewEntry } from "@/modules/reviews/history/review-entry";

import { carriedScope, type ScopeSource } from "@/modules/reviews/history/review-scope";

/** How many each list tab holds. The scope narrows Reviews and Feedback. A count that is not known yet is left out. */
export type ReviewTabCounts = Partial<
	Record<"reviews" | "checks" | "findings" | "feedback", number>
>;

/** The list that each page shows. The settings are not a list. */
const COUNTED: Partial<Record<PageId, keyof ReviewTabCounts>> = {
	"all-reviews": "reviews",
	"review-checks": "checks",
	"review-findings": "findings",
	"sent-feedback": "feedback",
};

export const NO_COUNTS: ReviewTabCounts = {};

const ENTRY = "all-reviews" satisfies PageId;

export interface ReviewTabsProps {
	workspaceSlug: string;
	/** The count behind each list's name. */
	counts?: ReviewTabCounts;
}

/** The tabs of the sidebar entry, with a count beside the name of each list. */
export function ReviewTabs({ workspaceSlug, counts = NO_COUNTS }: ReviewTabsProps) {
	const title = entryLabel(ENTRY);
	const tabs = reviewEntry(workspaceSlug).pages;
	return (
		<LineTabsRail render={<nav aria-label={title} />} className="justify-start gap-x-4 gap-y-1">
			{tabs.map(({ id, link, tab: label = title }) => {
				const list = COUNTED[id];
				const count = list && counts[list];
				const total = count === undefined ? undefined : formatNumber(count);
				const shown = count === undefined ? undefined : formatCompactNumber(count);
				const fullCount = shown === total ? undefined : total;
				return (
					<PageTabLink
						key={id}
						page={id}
						// "Reviews, 1,688": the comma keeps a screen reader from reading one number. The space
						// after the label keeps the visible words apart in the page's text (WCAG 2.5.3).
						aria-label={shown === undefined ? undefined : `${label}, ${shown}`}
						aria-description={fullCount}
						render={
							<Link
								{...link}
								// Each page of the reviews keeps the shared scope: a person, practices, a date range
								// and the selection. A page's own facets stay behind.
								search={
									list === undefined
										? link.search
										: (previous: ScopeSource) => carriedScope(previous)
								}
								activeOptions={{ exact: true, includeSearch: false }}
							/>
						}
					>
						{label}
						{shown !== undefined && " "}
						{list !== undefined && (
							<span
								aria-hidden
								title={fullCount}
								// Keep the tabs in place when a count of up to three digits arrives or changes.
								className="min-w-[3ch] font-normal text-muted-foreground tabular-nums"
							>
								{shown}
							</span>
						)}
					</PageTabLink>
				);
			})}
		</LineTabsRail>
	);
}
