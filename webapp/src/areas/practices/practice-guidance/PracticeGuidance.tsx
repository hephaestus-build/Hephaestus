import type { ReactNode } from "react";
import type { PracticeStanding } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { hasText } from "@/lib/text";

import { PracticeGuideMarkdown } from "./PracticeGuideMarkdown";
import { type PracticeGuidanceState, PracticeIntro } from "./PracticeIntro";
import { countWords, guideWords, readTime } from "./read-time";

export type PracticeWords = Pick<PracticeStanding, "whyItMatters" | "whatGoodLooksLike">;

/**
 * Whether a practice's guidance has anything to hold: the introduction's words, a picture or a
 * guide, or a note about the practice. Until the guidance answers, the picture may still come.
 */
export function offersGuide(
	words: PracticeWords,
	guidance: PracticeGuidanceState,
	hasNote: boolean,
) {
	if (hasNote || hasText(words.whyItMatters) || hasText(words.whatGoodLooksLike)) {
		return true;
	}
	return guidance.status !== "ready" || guidance.visual != null || guidance.guide != null;
}

export interface PracticeGuidanceProps {
	words: PracticeWords;
	guidance: PracticeGuidanceState;
	/** A sentence about the practice that leads the guidance, such as why it has no standing. */
	note?: string;
	afterIntro?: ReactNode;
	headingLevel?: 2 | 3;
}

/**
 * What explains the practice: why it matters with its picture, then its guide. A practice's level
 * holds it in its Guide tab, so it never stands between the tab rail and the feedback or an
 * observation a link opened.
 */
export function PracticeGuidance({
	words,
	guidance,
	note,
	afterIntro,
	headingLevel = 3,
}: PracticeGuidanceProps) {
	const guide = guidance.status === "ready" ? (guidance.guide ?? undefined) : undefined;
	// "At a glance" heads the lead and the picture with its caption; without both a lead and a
	// picture it is left out, and the caption alone keeps its own label.
	const visual = guidance.status === "ready" ? (guidance.visual ?? undefined) : undefined;
	const glance = hasText(words.whyItMatters) || visual !== undefined;
	// Only the words shown: the lead and the caption, never the picture's own labels.
	const glanceWords =
		countWords(words.whyItMatters ?? "") + countWords(words.whatGoodLooksLike ?? "");
	const intro = <PracticeIntro practice={words} guidance={guidance} />;
	return (
		<div className="flex min-w-0 flex-col gap-6">
			{hasText(note) && <p className="max-w-2xl text-sm">{note}</p>}
			{glance ? (
				<Section
					size="lg"
					level={headingLevel}
					title={<TitleWithReadTime title="At a glance" words={glanceWords} />}
				>
					{intro}
				</Section>
			) : (
				intro
			)}
			{afterIntro}
			{guide && (
				<Section
					size="lg"
					level={headingLevel}
					title={<TitleWithReadTime title="Practice guide" words={guideWords(guide.markdown)} />}
				>
					<PracticeGuideMarkdown guide={guide} headingLevel={headingLevel === 2 ? 3 : 4} />
				</Section>
			)}
		</div>
	);
}

/** A guidance heading with its read time as a muted suffix: "Practice guide · 4 min read". */
function TitleWithReadTime({ title, words }: { title: string; words: number }) {
	return (
		<>
			{title} <span className="text-sm font-normal text-muted-foreground">· {readTime(words)}</span>
		</>
	);
}
