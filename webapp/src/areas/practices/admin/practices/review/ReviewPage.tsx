import { ScanEye } from "lucide-react";
import { type ReactNode, startTransition, useOptimistic } from "react";

import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";

import type { ReviewReadinessState } from "./review-readiness";
import { REVIEW_SECTIONS, type ReviewSectionId } from "./review-sections";
import { ReviewReadinessBanner } from "./ReviewReadinessBanner";

export interface ReviewPageProps {
	section: ReviewSectionId;
	/** Opens a section. The tab shows it until the returned navigation ends. */
	onSectionChange: (section: ReviewSectionId) => Promise<void>;
	/**
	 * Absent until the workspace is known. The tabs render meanwhile rather than a spinner: a banner
	 * that guessed at the answer would be reassuring on exactly the evidence it does not have.
	 */
	readiness: ReviewReadinessState | undefined;
	/** The way out of the banner, from the route that knows the reader's role. */
	readinessAction?: ReactNode;
	/**
	 * The three tab bodies, as elements. Passing an element does not run it — the tabs mount only the
	 * open panel — so the sections a reader has not opened cost nothing, which is the whole reason
	 * this page hands its bodies down instead of composing them here.
	 */
	sections: Record<ReviewSectionId, ReactNode>;
}

export function ReviewPage({
	section,
	onSectionChange,
	readiness,
	readinessAction,
	sections,
}: ReviewPageProps) {
	// The tab moves at once: the section's data loads before the address changes.
	const [shown, show] = useOptimistic(section);
	const active = REVIEW_SECTIONS.find((candidate) => candidate.id === shown);

	return (
		<PageLayout>
			<PageHeader icon={<ScanEye />} title="Review settings" description={active?.description} />
			{readiness && (
				<ReviewReadinessBanner readiness={readiness}>{readinessAction}</ReviewReadinessBanner>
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
				{/* Wrapping: the labels do not fit on one narrow line, and a tab list that overflows drags
				    the whole page sideways rather than scrolling. `h-auto` is restated under the
				    orientation variant, which otherwise wins with its `h-8`; the triggers keep the
				    primitive's height, so the active one sits inside the track like every other tab list. */}
				<TabsList className="w-full flex-wrap justify-start group-data-[orientation=horizontal]/tabs:h-auto sm:w-fit">
					{REVIEW_SECTIONS.map((candidate) => (
						<TabsTrigger key={candidate.id} value={candidate.id} className="flex-none px-3">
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
