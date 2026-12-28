import { Link } from "@tanstack/react-router";

import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { entryLabel, type PageId } from "@/lib/navigation-labels";
import { formatCompactNumber, formatNumber } from "@/lib/numbers";

import type { ReviewRange } from "./review-range";
import { carriedScope, type ScopeSource } from "./review-scope";

/** How many each list tab holds under the shared scope; a tab whose count is not known yet is left out. */
export type ReviewTabCounts = Partial<
	Record<"reviews" | "results" | "problems" | "feedback", number>
>;

/** The list that each page shows. The overview and the settings are not lists. */
const COUNTED: Partial<Record<PageId, keyof ReviewTabCounts>> = {
	"all-reviews": "reviews",
	"review-observations": "results",
	"review-problems": "problems",
	"sent-feedback": "feedback",
};

export const NO_COUNTS: ReviewTabCounts = {};

export interface ReviewTabsProps {
	workspaceSlug: string;
	/** Reviews, or Mentoring, whose feedback list reads the same reviews. */
	entry: "practice-reviews" | "sent-feedback";
	/** The count behind each list's name, under the shared scope. */
	counts?: ReviewTabCounts;
}

/** The tabs of the sidebar entry, with a count beside the name of each list. */
export function ReviewTabs({ workspaceSlug, entry, counts = NO_COUNTS }: ReviewTabsProps) {
	const title = entryLabel(entry);
	const tabs = workspaceAdminEntries({ workspaceSlug, isOwner: false })
		.filter(({ id }) => id === entry)
		.flatMap(({ pages }) => pages);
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
									list === undefined && id !== "practice-reviews"
										? link.search
										: (previous: ScopeSource & { range?: ReviewRange }) => ({
												...carriedScope(previous),
												range: previous.range,
											})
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
