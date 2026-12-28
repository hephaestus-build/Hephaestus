import { type ReactNode, startTransition, useOptimistic } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";

import type { ReviewSectionId } from "@/components/practice-vocabulary/practice-setup-address";
import type { ReviewReadinessState } from "@/components/practice-vocabulary/review-readiness";
import { ReviewReadinessBanner } from "@/components/practice-vocabulary/ReviewReadinessBanner";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { REVIEW_SECTIONS } from "./review-sections";

export interface ReviewSettingsPageProps {
	section: ReviewSectionId;
	/** The tabs of Reviews, with the counts of its lists. */
	tabs?: ReactNode;
	/** Opens a section. The tab shows it until the returned navigation ends. */
	onSectionChange: (section: ReviewSectionId) => Promise<void>;
	/** Pass undefined while the workspace loads to hide the banner. */
	readiness: ReviewReadinessState | undefined;
	workspaceSlug: string;
	/** Pass a React element for each tab so inactive panels do not mount. */
	sections: Record<ReviewSectionId, ReactNode>;
}

/** Workspace admins choose how to send feedback and which work to review. Only the active tab loads its data. */
export function ReviewSettingsPage({
	section,
	tabs,
	onSectionChange,
	readiness,
	workspaceSlug,
	sections,
}: ReviewSettingsPageProps) {
	// The tab moves at once: the section's data loads before the address changes.
	const [shown, show] = useOptimistic(section);
	const active = REVIEW_SECTIONS.find((candidate) => candidate.id === shown);

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["review-settings"]}
				tabs={tabs}
				description={active?.description}
			/>
			{readiness && (
				<ReviewReadinessBanner
					readiness={readiness}
					workspaceSlug={workspaceSlug}
					inReviewSettings
				/>
			)}
			<Tabs
				value={shown}
				onValueChange={(next) => {
					const opened = REVIEW_SECTIONS.find((candidate) => candidate.id === next);
					if (opened) {
						startTransition(async () => {
							show(opened.id);
							await onSectionChange(opened.id);
						});
					}
				}}
				className="gap-6"
			>
				<TabsList aria-label="Review settings" className="flex-wrap justify-start">
					{REVIEW_SECTIONS.map((candidate) => (
						<TabsTrigger key={candidate.id} value={candidate.id} className="flex-none">
							{candidate.label}
						</TabsTrigger>
					))}
				</TabsList>
				{REVIEW_SECTIONS.map((candidate) => (
					<TabsContent key={candidate.id} value={candidate.id}>
						{sections[candidate.id]}
					</TabsContent>
				))}
			</Tabs>
		</PageLayout>
	);
}
