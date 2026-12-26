import type { PracticeDefinition } from "@/api/types.gen";

import source from "@bundled-practices/decisions-and-documentation/published-decisions-name-the-alternatives/practice.md?raw";
import { practiceText } from "@practice-folders";

const practice = practiceText(
	"decisions-and-documentation",
	"published-decisions-name-the-alternatives",
	source,
);
const { definition } = practice;

export const realPracticeDefinition = {
	name: definition.name,
	reviewOn: { events: definition.reviewOn.events, state: {} },
	appliesWhen: null,
	about: "AUTHOR",
	reads: {
		contract: definition.reads.contract,
		sources: [{ source: "docs.document.core", need: "COMPLETE" }],
	},
	reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
	criteria: definition.criteria,
	script: null,
	scan: null,
	lineNotes: definition.lineNotes,
	questions: null,
	guidance: {
		whyItMatters: definition.guidance.whyItMatters,
		whatGoodLooksLike: definition.guidance.whatGoodLooksLike,
		goingWell: definition.guidance.goingWell,
		visual: null,
		guide: null,
	},
} satisfies PracticeDefinition;

export const realPracticeSlug = practice.slug;
export const realPracticeKind = practice.kind;
