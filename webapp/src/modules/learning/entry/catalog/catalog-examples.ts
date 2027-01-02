import type {
	CatalogContent,
	LearningCatalogEntry,
	LearningCatalogItem,
	LearningType,
} from "@/api/types.gen";

import { kindOf } from "@/modules/learning/entry/learning-examples";
import { competencyText, practiceText } from "@/modules/learning/entry/manage-examples";
import { firstText } from "@/modules/learning/entry/what-helps";

function content(
	type: LearningType,
	name: string,
	summary: string,
	rest: Partial<CatalogContent> = {},
): CatalogContent {
	return {
		text: { ...firstText(type, name), summary },
		icon: null,
		color: null,
		helpedBy: [],
		...rest,
	};
}

/** Without more, an entry is as Hephaestus brings it, and every workspace can take it. */
function entry(
	type: LearningType,
	key: string,
	own: CatalogContent,
	rest: Partial<LearningCatalogEntry> = {},
): LearningCatalogEntry {
	return {
		key,
		kind: kindOf(type),
		type,
		content: own,
		released: own,
		base: null,
		state: "RELEASED",
		offered: true,
		tag: `tag-of-${key}`,
		...rest,
	};
}

const limitingWork = content(
	"COMPETENCY",
	"Limiting work to one thing",
	"One issue, one change, one commit: each does one thing.",
	{ icon: "Layers", color: "blue", helpedBy: ["make-parts-that-work-alone", "one-logical-change"] },
);

const logicalChange: CatalogContent = {
	...content("PRACTICE", practiceText.name, practiceText.summary, {
		helpedBy: ["stacked-changes"],
	}),
	text: practiceText,
};

const workingTogether: CatalogContent = {
	text: competencyText,
	icon: "Users",
	color: "purple",
	helpedBy: ["pair-on-risky-changes"],
};

/** One entry for each way that its text can stand to the one from Hephaestus. */
export const catalogEntries: LearningCatalogEntry[] = [
	entry("COMPETENCY", "limiting-work", limitingWork),
	entry("COMPETENCY", "working-together", workingTogether, {
		state: "CHANGED_HERE",
		released: {
			...workingTogether,
			text: { ...competencyText, name: "Teamwork" },
			color: "blue",
			helpedBy: [],
		},
	}),
	entry(
		"COMPETENCY",
		"explaining-decisions",
		content("COMPETENCY", "Explaining decisions", "A teammate can follow why it is so."),
		{ state: "OWN", released: null },
	),
	entry(
		"LEARNING_OUTCOME",
		"make-parts-that-work-alone",
		content(
			"LEARNING_OUTCOME",
			"Make parts that work alone",
			"You can split a change so that each part can be merged.",
			{ helpedBy: ["one-logical-change"] },
		),
	),
	entry("PRACTICE", "one-logical-change", logicalChange, {
		state: "RELEASE_WAITING",
		released: {
			...logicalChange,
			text: {
				...practiceText,
				summary: "Each commit does one thing. A reviewer follows the change one step at a time.",
			},
			helpedBy: [],
		},
	}),
	entry(
		"PRACTICE",
		"pair-on-risky-changes",
		{
			...content("PRACTICE", "Pair on risky changes", "Two people look at it while it is written."),
			text: {
				...firstText("PRACTICE", "Pair on risky changes"),
				summary: "Two people look at it while it is written.",
				page: "Ask somebody who knows the part that you change.",
			},
		},
		{ state: "NO_LONGER_RELEASED", released: null, offered: false },
	),
	entry(
		"GUIDE",
		"stacked-changes",
		{
			...content("GUIDE", "How to stack changes", "Small changes that build on each other."),
			text: {
				...firstText("GUIDE", "How to stack changes"),
				summary: "Small changes that build on each other.",
				page: "Start with the change that needs nothing else.",
			},
		},
		{ state: "OWN", released: null },
	),
	entry(
		"ACTIVITY",
		"write-down-one-decision",
		{
			...content("ACTIVITY", "Write down one decision", "Say what you chose and why."),
			text: {
				...firstText("ACTIVITY", "Write down one decision"),
				summary: "Say what you chose and why.",
				doneWhen: "A teammate read it and has no question.",
			},
		},
		{ offered: false },
	),
];

/** An entry as the list names it. */
export const itemOf = ({
	key,
	kind,
	type,
	content: { text, icon, color, helpedBy },
	state,
	offered,
	tag,
}: LearningCatalogEntry): LearningCatalogItem => ({
	key,
	kind,
	type,
	name: text.name,
	summary: text.summary,
	icon,
	color,
	helpedBy,
	state,
	offered,
	tag,
});

export const catalogListItems = catalogEntries.map(itemOf);

export function catalogEntryByKey(key: string): LearningCatalogEntry {
	const found = catalogEntries.find((candidate) => candidate.key === key);
	if (found === undefined) {
		throw new Error(`The catalog examples have no entry ${key}`);
	}
	return found;
}
