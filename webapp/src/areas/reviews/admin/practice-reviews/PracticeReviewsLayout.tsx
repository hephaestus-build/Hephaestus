import { type ReactElement, type ReactNode, useState } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { entryLabel } from "@/lib/navigation-labels";

import { GlobalScopeSlot } from "./GlobalScopeRow";
import { type ReviewTabCounts, ReviewTabs, type ReviewTabsProps } from "./ReviewTabs";

export interface PracticeReviewsLayoutProps {
	workspaceSlug: string;
	/** The sidebar entry of the open list. Feedback reads the reviews too, and is a tab of Mentoring. */
	entry?: ReviewTabsProps["entry"];
	/**
	 * The count behind each list tab's name, under the shared scope. The overview has none: it is not
	 * a list.
	 */
	counts?: ReviewTabCounts;
	description?: ReactNode;
	actions?: ReactElement;
	/**
	 * The record tracked from a row (`ReviewSelectionBar`). It goes in the row of the
	 * scope, because it narrows every list.
	 */
	selection?: ReactNode;
	children: ReactNode;
}

export function PracticeReviewsLayout({
	workspaceSlug,
	entry = "practice-reviews",
	counts,
	description,
	actions,
	selection,
	children,
}: PracticeReviewsLayoutProps) {
	const [scopeElement, setScopeElement] = useState<HTMLDivElement | null>(null);
	return (
		<PageLayout>
			<GlobalScopeSlot
				element={scopeElement}
				selection={selection}
				// Feedback is the only list of Mentoring, so there the scope says nothing of others.
				label={entry === "practice-reviews" ? "Applies to every list" : undefined}
			>
				<div className="space-y-4">
					<PageHeader
						title={entryLabel(entry)}
						tabs={<ReviewTabs workspaceSlug={workspaceSlug} entry={entry} counts={counts} />}
						description={description}
						actions={actions}
					/>
					<div ref={setScopeElement} className="empty:hidden" />
				</div>
				{children}
			</GlobalScopeSlot>
		</PageLayout>
	);
}
