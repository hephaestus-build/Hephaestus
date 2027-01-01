import { type ReactNode, useState } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { entryLabel, PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { GlobalScopeSlot } from "./GlobalScopeRow";
import { type ReviewTabCounts, ReviewTabs } from "./ReviewTabs";

export interface PracticeReviewsLayoutProps {
	workspaceSlug: string;
	/** The overview is a sidebar entry of its own, so it has its own title and no tabs. */
	overview?: boolean;
	/** The count behind each list tab's name, under the shared scope. */
	counts?: ReviewTabCounts;
	description?: ReactNode;
	/** The id of the page's heading, for a page that gives it focus when a drawer closes. */
	headingId?: string;
	/**
	 * The record tracked from a row (`ReviewSelectionBar`). It goes in the row of the
	 * scope, because it narrows every list.
	 */
	selection?: ReactNode;
	children: ReactNode;
}

export function PracticeReviewsLayout({
	workspaceSlug,
	overview = false,
	counts,
	description,
	headingId,
	selection,
	children,
}: PracticeReviewsLayoutProps) {
	const [scopeElement, setScopeElement] = useState<HTMLDivElement | null>(null);
	return (
		<PageLayout>
			<GlobalScopeSlot element={scopeElement} selection={selection} label="Applies to every list">
				<div className="space-y-4">
					{overview ? (
						<PageHeader
							title={PAGE_LABELS["practice-reviews"]}
							description={description}
							headingId={headingId}
						/>
					) : (
						<PageHeader
							title={entryLabel("all-reviews")}
							tabs={<ReviewTabs workspaceSlug={workspaceSlug} counts={counts} />}
							description={description}
							headingId={headingId}
						/>
					)}
					<div ref={setScopeElement} className="empty:hidden" />
				</div>
				{children}
			</GlobalScopeSlot>
		</PageLayout>
	);
}
