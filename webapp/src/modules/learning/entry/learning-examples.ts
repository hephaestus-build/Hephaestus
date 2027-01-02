import type {
	LearningActivity,
	LearningEntry,
	LearningKind,
	LearningOutcome,
	LearningResource,
	LearningSource,
	LearningType,
	LinkedLearningEntry,
} from "@/api/types.gen";
import { type ExampleText, exampleTexts } from "./learning-example-texts";

export function kindOf(type: LearningType): LearningKind {
	if (type === "ACTIVITY") {
		return "ACTIVITY";
	}
	return type === "COMPETENCY" || type === "LEARNING_OUTCOME" ? "OUTCOME" : "RESOURCE";
}

function textOf(key: string): ExampleText {
	const text = exampleTexts.find((candidate) => candidate.key === key);
	if (text === undefined) {
		throw new Error(`No example entry ${key}`);
	}
	return text;
}

function sourceOf({ type, webAddress, place }: ExampleText): LearningSource | null {
	if (kindOf(type) !== "RESOURCE") {
		return null;
	}
	if (webAddress !== undefined) {
		return "WEB";
	}
	return place === undefined ? "PAGE" : "ITEM";
}

const linkTo = (text: ExampleText): LinkedLearningEntry => ({
	key: text.key,
	kind: kindOf(text.type),
	type: text.type,
	name: text.name,
	state: "ACTIVE",
	summary: text.summary,
	minutes: text.minutes ?? null,
	source: sourceOf(text),
});

const linksOf = ({ key, helpedBy = [] }: ExampleText) => ({
	helpedBy: helpedBy.map((helper) => linkTo(textOf(helper))),
	helpsWith: exampleTexts.filter((other) => other.helpedBy?.includes(key) === true).map(linkTo),
});

const byName = (one: { name: string }, other: { name: string }) =>
	one.name.localeCompare(other.name);

export const exampleOutcomes: LearningOutcome[] = exampleTexts.flatMap((text) =>
	text.type === "COMPETENCY" || text.type === "LEARNING_OUTCOME"
		? [
				{
					key: text.key,
					type: text.type,
					name: text.name,
					summary: text.summary,
					icon: text.icon ?? null,
					color: text.color ?? null,
					...linksOf(text),
				},
			]
		: [],
);

export const exampleActivities: LearningActivity[] = exampleTexts
	.filter(({ type }) => type === "ACTIVITY")
	.map((text) => ({
		key: text.key,
		name: text.name,
		summary: text.summary,
		doneWhen: text.doneWhen ?? "",
		minutes: text.minutes ?? null,
		...linksOf(text),
	}))
	.sort(byName);

export const exampleResources: LearningResource[] = exampleTexts
	.flatMap((text): LearningResource[] => {
		const source = sourceOf(text);
		return source === null ||
			text.type === "ACTIVITY" ||
			text.type === "COMPETENCY" ||
			text.type === "LEARNING_OUTCOME"
			? []
			: [
					{
						key: text.key,
						type: text.type,
						name: text.name,
						summary: text.summary,
						source,
						...linksOf(text),
					},
				];
	})
	.sort(byName);

/** The page of an example entry. */
export function exampleEntry(key: string): LearningEntry {
	const text = textOf(key);
	return {
		key,
		kind: kindOf(text.type),
		type: text.type,
		state: "ACTIVE",
		name: text.name,
		summary: text.summary,
		icon: text.icon ?? null,
		color: text.color ?? null,
		page: text.page ?? null,
		pictures: text.pictures ?? [],
		doneWhen: text.doneWhen ?? null,
		minutes: text.minutes ?? null,
		source: sourceOf(text),
		webAddress: text.webAddress ?? null,
		place: text.place ?? null,
		placeHidden: false,
		version: 1,
		publishedAt: new Date("2027-01-02T08:00:00Z"),
		...linksOf(text),
	};
}
