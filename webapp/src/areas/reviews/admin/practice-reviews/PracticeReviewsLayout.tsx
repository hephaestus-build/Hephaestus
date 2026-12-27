import { Link } from "@tanstack/react-router";
import { type ReactNode, useState } from "react";

import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { formatCompactNumber, formatNumber } from "@/lib/numbers";

import { GlobalScopeSlot } from "./GlobalScopeRow";
import { carriedScope, type ScopeSource } from "./review-scope";

const SECTIONS = [
	{ to: "/w/$workspaceSlug/admin/practices/reviews/overview", label: "Overview", tab: "overview" },
	{ to: "/w/$workspaceSlug/admin/practices/reviews", label: "Reviews", tab: "reviews" },
	{
		to: "/w/$workspaceSlug/admin/practices/reviews/results",
		label: "Observations",
		tab: "results",
	},
	{
		to: "/w/$workspaceSlug/admin/practices/reviews/problems",
		label: "Problems",
		tab: "problems",
	},
	{ to: "/w/$workspaceSlug/admin/practices/reviews/feedback", label: "Feedback", tab: "feedback" },
] as const;

/** How many each list tab holds under the shared scope; a tab whose count is not known yet is left out. */
export type ReviewTabCounts = Partial<
	Record<"reviews" | "results" | "problems" | "feedback", number>
>;

const NO_COUNTS: ReviewTabCounts = {};

export interface PracticeReviewsLayoutProps {
	workspaceSlug: string;
	back?: ReactNode;
	/**
	 * The count behind each list tab's name, under the shared scope. The overview has none: it is not
	 * a list.
	 */
	counts?: ReviewTabCounts;
	/**
	 * The record tracked from a row (`ReviewSelectionBar`). It goes in the row above the tabs, after
	 * the scope, because it narrows every tab.
	 */
	selection?: ReactNode;
	children: ReactNode;
}

export function PracticeReviewsLayout({
	workspaceSlug,
	back,
	counts = NO_COUNTS,
	selection,
	children,
}: PracticeReviewsLayoutProps) {
	const [scopeElement, setScopeElement] = useState<HTMLDivElement | null>(null);
	return (
		<PageLayout>
			<GlobalScopeSlot element={scopeElement} selection={selection}>
				<div className="space-y-4">
					<PageHeader back={back} title="Practice reviews" />
					<div ref={setScopeElement} className="empty:hidden" />
					<LineTabsRail
						render={<nav aria-label="Practice review sections" />}
						className="justify-start gap-x-4 gap-y-1"
					>
						{SECTIONS.map(({ to, label, tab }) => {
							const count = tab === "overview" ? undefined : counts[tab];
							const total = count === undefined ? undefined : formatNumber(count);
							// Five digits and their separator fit in the reserved slot.
							const shown = count === undefined ? undefined : formatCompactNumber(count);
							const fullCount = shown === total ? undefined : total;
							return (
								<LineTabsLink
									key={to}
									// "Reviews, 1,688": the comma keeps a screen reader from reading one number. The space
									// after the label keeps the visible words apart in the page's text (WCAG 2.5.3).
									aria-label={shown === undefined ? undefined : `${label}, ${shown}`}
									aria-description={fullCount}
									render={
										<Link
											to={to}
											params={{ workspaceSlug }}
											// Every tab keeps the shared scope: a person, practices, a date range and the
											// selection. A tab's own facets stay behind.
											search={(previous: ScopeSource) => carriedScope(previous)}
											activeOptions={{ exact: true, includeSearch: false }}
										/>
									}
								>
									{label}
									{shown !== undefined && " "}
									{tab !== "overview" && (
										<span
											aria-hidden
											title={fullCount}
											// Keep the tab width and wrap points when the counts arrive or change.
											className="w-[6ch] truncate font-normal text-muted-foreground tabular-nums"
										>
											{shown}
										</span>
									)}
								</LineTabsLink>
							);
						})}
					</LineTabsRail>
				</div>
				{children}
			</GlobalScopeSlot>
		</PageLayout>
	);
}
