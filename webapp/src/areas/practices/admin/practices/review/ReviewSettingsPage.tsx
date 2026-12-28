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
				description={shown === "feedback-mode" ? undefined : active?.description}
			/>
			<Tabs
				orientation="horizontal"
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
				className="gap-5"
			>
				<div className="flex flex-wrap items-center justify-between gap-3">
					<TabsList aria-label="Review settings" className="flex-wrap">
						{REVIEW_SECTIONS.map((candidate) => (
							<TabsTrigger key={candidate.id} value={candidate.id} className="flex-none">
								{candidate.label}
							</TabsTrigger>
						))}
					</TabsList>
					{readiness && (
						<ReviewReadinessBanner
							readiness={readiness}
							workspaceSlug={workspaceSlug}
							inReviewSettings
						/>
					)}
				</div>
				{REVIEW_SECTIONS.map((candidate) => (
					<TabsContent key={candidate.id} value={candidate.id}>
						{sections[candidate.id]}
					</TabsContent>
				))}
			</Tabs>
		</PageLayout>
	);
}
