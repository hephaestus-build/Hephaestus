import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { problemStatusOf } from "@/lib/problem-detail";

import { PracticeGuidance, type PracticeWords } from "./PracticeGuidance";
import type { PracticeGuidanceState } from "./PracticeIntro";

export interface PracticeGuidanceOnlyProps {
	/** The name and words of the practice, from the workspace's catalog. */
	words: PracticeWords;
	guidance: PracticeGuidanceState;
}

const GUIDANCE_ONLY = "This practice offers guidance without automated review.";

/**
 * A practice with no standing for the reader, shown from its words and guidance alone: what it is
 * and why it matters, while that loads, or why it cannot be shown.
 */
export function PracticeGuidanceOnly({ words, guidance }: PracticeGuidanceOnlyProps) {
	if (guidance.status === "ready") {
		return (
			<>
				<p className="max-w-2xl text-sm">{GUIDANCE_ONLY}</p>
				<PracticeGuidance words={words} guidance={guidance} />
			</>
		);
	}
	if (guidance.status === "loading") {
		return (
			<div className="flex max-w-2xl flex-col gap-2" aria-busy="true">
				<span className="sr-only">Loading this practice…</span>
				<Skeleton className="h-5 w-full" />
				<Skeleton className="h-5 w-3/4" />
			</div>
		);
	}
	if (problemStatusOf(guidance.error) === 404) {
		return (
			<p className="text-sm text-muted-foreground">
				We could not find this practice. Check the link, or ask a workspace admin whether this
				workspace reviews it.
			</p>
		);
	}
	// Any other failure says nothing about whether the practice exists, so it offers the retry.
	return (
		<QueryErrorAlert
			error={guidance.error}
			title="We could not load this practice"
			pending={guidance.pending}
			onRetry={guidance.onRetry}
		/>
	);
}
