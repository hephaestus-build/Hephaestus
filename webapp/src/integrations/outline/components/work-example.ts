import type { GetWorkItemResponse, OutlineDetail } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

const origin = {
	provider: "OUTLINE",
	sourceKey: "OUTLINE/notes.example.org",
	host: "notes.example.org",
};
const person = (id: string, title: string) =>
	exampleReference({
		...origin,
		kind: "person",
		id,
		title,
		url: `https://notes.example.org/settings/members?query=${id}`,
	});
const lena = person("u-lena", "Lena Ortiz");
const jean = person("u-jean", "Jean Park");
const tomas = person("u-tomas", "Tomás Reyes");

const collection = exampleReference({
	...origin,
	kind: "docs.collection",
	id: "field-guides",
	title: "Field guides",
	url: "https://notes.example.org/collection/field-guides",
});

const text = `A closed stop is still part of a saved route. This page says what a rider sees while the stop is closed, and what the directions do.

# What the rider sees

The stop stays on the map with a closed mark and the date it opens again. The route keeps its shape, so a rider can tell that nothing else changed.

- The stop name stays where it was.
- A line under the name says "Closed until 14 March".
- The stop is grey on the map, and the line through it is dashed.

# What the directions do

The directions skip a closed stop. The first step names the stop that they skip, so the shorter route is not a surprise.

1. Find each closed stop on the route.
2. Join the stop before it to the stop after it.
3. Add the skipped stop to the first step.

## When every stop is closed

Show the route without directions. Say that the route opens again on the earliest reopening date.

# Check your change

Open a saved route with one closed stop on a phone. Read the first step aloud. If it does not name the closed stop, the change is not finished.`;

const detail: OutlineDetail = {
	author: lena,
	publishedAt: daysBefore(6),
	collectionIcon: "🧭",
	collectionColor: "#0366D6",
	text,
	comments: [
		{
			id: "c1",
			author: jean,
			createdAt: daysBefore(4),
			updatedAt: daysBefore(4),
			anchor: 'A line under the name says "Closed until 14 March".',
			body: "What does the line say when we do not know the reopening date?",
		},
		{
			id: "c2",
			parent: "c1",
			author: lena,
			createdAt: daysBefore(3),
			updatedAt: hoursBefore(70),
			body: 'Then it says "Closed for now". I added that case to the list.',
			resolvedAt: daysBefore(2),
			resolver: jean,
		},
		{
			id: "c3",
			author: tomas,
			createdAt: hoursBefore(20),
			updatedAt: hoursBefore(20),
			anchor: "Read the first step aloud.",
			body: "I tried this with the screen reader on. The first step reads well. The dashed line has no text alternative yet.",
		},
		{
			id: "c4",
			parent: "c3",
			author: lena,
			createdAt: hoursBefore(5),
			updatedAt: hoursBefore(5),
			body: "Good catch. I will add it to the map legend and link the change here.",
		},
	],
	revisions: [
		{ id: "0b6f6f0e-58a1-4f0b-9d1c-2f1f0a6d7c11", author: lena, createdAt: daysBefore(6) },
		{ id: "5d2b1c9a-7e43-4a8e-b0f6-91c3d2e4a7b2", author: lena, createdAt: daysBefore(3) },
		{ id: "c8a4e2d1-3b5f-4c6a-8e9d-7f0a1b2c3d4e", author: jean, createdAt: daysBefore(1) },
	],
};

/** A complete document: the whole text, every comment with its author, and all revisions. */
export const documentWork = {
	asOf: hoursBefore(1),
	revision: "c8a4e2d1-3b5f-4c6a-8e9d-7f0a1b2c3d4e",
	item: {
		id: "7302",
		kind: "docs.document",
		lastActivityAt: daysBefore(1),
		lastActivityKind: "REVISED",
		reference: exampleReference({
			...origin,
			kind: "docs.document",
			id: "7302",
			itemId: "7302",
			title: "Show a closed stop on a saved route",
			path: "Field guides",
			url: "https://notes.example.org/doc/show-a-closed-stop-on-a-saved-route-Qm3xV8n2Lp",
			state: { code: "PUBLISHED", name: "Published" },
			place: collection,
		}),
	},
	outline: { ...detail, revision: "c8a4e2d1-3b5f-4c6a-8e9d-7f0a1b2c3d4e" },
	history: [
		{ kind: "PUBLISHED", occurredAt: daysBefore(6), actor: lena },
		{ kind: "REVISED", occurredAt: daysBefore(3), actor: lena },
		{ kind: "REVISED", occurredAt: daysBefore(1), actor: jean },
	],
	relations: [],
} satisfies GetWorkItemResponse;

export const documentOrigin = documentWork.item.reference.origin;
export const documentCollection = collection;
export const documentDetail = detail;
