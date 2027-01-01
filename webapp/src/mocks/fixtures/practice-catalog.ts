import type { PracticeDefinition } from "@/api/types.gen";

import source from "@bundled-practices/decisions-and-documentation/published-decisions-name-the-alternatives/practice.md?raw";
import { practiceText } from "@practice-folders";

const practice = practiceText(
	"decisions-and-documentation",
	"published-decisions-name-the-alternatives",
	source,
);
const { definition } = practice;
const { whyItMatters } = definition.guidance;
if (whyItMatters === null) {
	throw new Error("The document practice needs a reason why it matters");
}

export const realPracticeDefinition = {
	name: definition.name,
	reviewOn: { events: definition.reviewOn.events, state: {} },
	appliesWhen: null,
	about: "AUTHOR",
	reads: {
		sources: definition.reads.sources,
		extensions: definition.reads.extensions ?? undefined,
	},
	reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
	criteria: definition.criteria,
	script: null,
	commentAtPlace: definition.commentAtPlace,
	guidance: {
		whyItMatters,
		whatGoodLooksLike: definition.guidance.whatGoodLooksLike,
		goingWell: definition.guidance.goingWell,
		visual: null,
		guide: null,
	},
} satisfies PracticeDefinition;

export const realPracticeSlug = practice.slug;
export const realPracticeKind = practice.kind;
