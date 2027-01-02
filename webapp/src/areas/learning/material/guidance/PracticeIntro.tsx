import { cn } from "cn";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { PracticeGuidanceDto, PracticeStanding } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { PracticeLead } from "@/domain/learning/PracticeLead";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { useSpinDelay } from "@/lib/use-spin-delay";

import { PRACTICE_VISUAL_WIDTH } from "@/domain/learning/PracticeVisual";
import { PracticeFigure } from "./PracticeFigure";

export type PracticeGuidanceState = PanelState<PracticeGuidanceDto>;

export interface PracticeIntroProps {
	/**
	 * The catalog's words, from the standing the level already holds: why the practice matters
	 * leads, and what good looks like captions the picture.
	 */
	practice: Pick<PracticeStanding, "whyItMatters" | "whatGoodLooksLike">;
	/** The picture, which arrives after the words. The guide is the level's Guide tab. */
	guidance: PracticeGuidanceState;
	/** The level of the "What good looks like" label: `h4` inside a record sheet's section. */
	headingLevel?: 2 | 4;
}

/**
 * The top of a practice's level: why it matters, then the visual with what good looks like as its
 * caption. The words come with the standing and show at once; only the picture's area waits or
 * fails. Everything shares one text column and the body size, `text-sm`, as the guide does: the lead
 * stands out by its place and its ink, not by a larger size.
 */
export function PracticeIntro({ practice, guidance, headingLevel = 2 }: PracticeIntroProps) {
	// `ssr: false`, or a level that mounts with the request in flight shows the skeleton at once.
	const showSkeleton = useSpinDelay(guidance.status === "loading", {
		delay: 1000,
		minDuration: 500,
		ssr: false,
	});
	// Undefined until the answer is in and the skeleton has had its minimum time.
	const settled = guidance.status === "loading" || showSkeleton ? undefined : guidance;
	const visual = settled?.status === "ready" ? (settled.visual ?? undefined) : undefined;
	const { whyItMatters: lead, whatGoodLooksLike: caption } = practice;

	if (
		!hasText(lead) &&
		!hasText(caption) &&
		!showSkeleton &&
		visual === undefined &&
		settled?.status !== "error"
	) {
		return null;
	}

	return (
		<section aria-label="Introduction" className="flex max-w-2xl flex-col gap-4">
			{hasText(lead) && <PracticeLead>{lead}</PracticeLead>}
			{showSkeleton && (
				<div className="flex flex-col gap-2 text-sm">
					<LoadingRegion label="Loading the picture for this practice…">
						<Skeleton className={cn("aspect-2/1 w-full rounded-md", PRACTICE_VISUAL_WIDTH)} />
					</LoadingRegion>
					{hasText(caption) && <p className="text-muted-foreground">{caption}</p>}
				</div>
			)}
			{visual && <PracticeFigure visual={visual} caption={caption} />}
			{settled?.status === "error" && (
				<p className="text-sm text-muted-foreground">
					We could not load the picture and guide for this practice.{" "}
					<Button variant="link" size="inline" pending={settled.pending} onClick={settled.onRetry}>
						{settled.pending ? "Retrying…" : "Try again"}
					</Button>
				</p>
			)}
			{settled !== undefined && visual === undefined && hasText(caption) && (
				<Section size="label" title="What good looks like" level={headingLevel}>
					<p className="text-sm text-pretty">{caption}</p>
				</Section>
			)}
		</section>
	);
}
