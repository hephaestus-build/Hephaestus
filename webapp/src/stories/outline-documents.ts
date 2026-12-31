import { millisecondsInDay } from "date-fns/constants";

import type { OutlineCollectionRow, OutlineDocumentRow, OutlineInsights } from "@/api/types.gen";
import { sam } from "@/integrations/items/token-examples";
import { notes } from "@/stories/integrations/examples";
import { daysBefore, hoursBefore, STORY_NOW } from "@/stories/story-clock";

const editor = { ...sam, origin: notes.origin };

function collection(id: string, title: string) {
	return { ...notes, id, kind: "docs.collection", title, place: undefined, state: undefined };
}
const fieldNotes = collection("field-notes", "Field notes");
const handbook = collection("handbook", "Handbook");

function document(
	id: string,
	title: string,
	place: ReturnType<typeof collection>,
	facts: Pick<OutlineDocumentRow, "lastEditedAt" | "revisions" | "unresolvedComments">,
): OutlineDocumentRow {
	return {
		...facts,
		id,
		collectionId: place.id,
		publishedAt: daysBefore(120),
		lastEditedBy: editor,
		reference: { ...notes, id, itemId: id, title, place },
	};
}

export const documents: OutlineDocumentRow[] = [
	document("river", "Crossing the river", fieldNotes, {
		lastEditedAt: hoursBefore(3),
		revisions: 7,
		unresolvedComments: 2,
	}),
	{
		...document("first-day", "Your first day", handbook, {
			lastEditedAt: daysBefore(12),
			revisions: 1,
			unresolvedComments: 0,
		}),
		lastEditedBy: undefined,
	},
];

/** A document whose title, collection and editor are as long as Outline allows people to write them. */
export const longDocument: OutlineDocumentRow = {
	...document(
		"long",
		"Which entrance to use at East Quay while the footbridge and the riverside path are closed for repairs",
		collection(
			"long-name",
			"Field notes of the routes along the river, the harbour and the old ferry",
		),
		{ lastEditedAt: daysBefore(2), revisions: 1240, unresolvedComments: 118 },
	),
	lastEditedBy: { ...editor, title: "Maximiliane Alexandrovna Featherstonehaugh-Cholmondeley" },
};

export const manyDocuments: OutlineDocumentRow[] = Array.from({ length: 60 }, (_, index) =>
	document(
		`guide-${index + 1}`,
		`Route guide ${index + 1}`,
		index % 3 === 0 ? handbook : fieldNotes,
		{
			lastEditedAt: daysBefore(index + 1),
			revisions: (index % 9) + 1,
			unresolvedComments: index % 4,
		},
	),
);

export const collections: OutlineCollectionRow[] = [fieldNotes, handbook].map(({ id, title }) => ({
	id,
	name: title,
	complete: true,
	state: "ACTIVE",
}));

const today = Math.floor(STORY_NOW / millisecondsInDay) * millisecondsInDay;

/** The last 30 UTC days, today included. */
export const month = {
	from: new Date(today - 29 * millisecondsInDay),
	to: new Date(today + millisecondsInDay),
};

const quietSince = new Date(today - 90 * millisecondsInDay);
const quiet = `quietSince=${quietSince.toISOString().slice(0, 10)}`;

export const now: OutlineInsights = {
	asOf: new Date(STORY_NOW),
	documents: { count: 26, query: "" },
	unresolved: { count: 4, query: "unresolved=true" },
	quiet: { count: 9, query: quiet },
	quietSince,
	days: [],
	collections: [
		{
			collectionId: fieldNotes.id,
			reference: fieldNotes,
			documents: { count: 18, query: "collection=field-notes" },
			unresolved: { count: 4, query: "collection=field-notes&unresolved=true" },
			quiet: { count: 9, query: `collection=field-notes&${quiet}` },
			lastEditedAt: hoursBefore(3),
		},
		{
			collectionId: handbook.id,
			reference: handbook,
			documents: { count: 8, query: "collection=handbook" },
			unresolved: { count: 0, query: "collection=handbook&unresolved=true" },
			quiet: { count: 0, query: `collection=handbook&${quiet}` },
			lastEditedAt: daysBefore(12),
		},
	],
};

export const period: OutlineInsights = {
	...now,
	documents: { count: 11, query: "", before: { count: 7, query: "" } },
	days: [2, 5, 6, 12, 13, 19, 27].map((day, index) => ({
		day: new Date(month.from.getTime() + day * millisecondsInDay),
		documents: { count: (index % 3) + 1, query: "" },
	})),
};
