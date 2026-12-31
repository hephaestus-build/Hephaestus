import type { NativeProps } from "@/integrations/native";
import type { Person } from "@/integrations/outline/components/Avatar";
import type { DocumentSummary } from "@/integrations/outline/items/document/DocumentRow";

export const mira = { id: "mira", name: "Mira Vale", color: "blue" } satisfies Person;
export const sol = { id: "sol", name: "Sol Marin", color: "green" } satisfies Person;
export const field = {
	name: "Field notes",
	description: "Routes we’ve walked, ridden or sailed.",
	icon: "collection",
	color: "#0366D6",
	documentCount: 28,
};
export const crossings = { title: "River crossings", emoji: "🌊" };
export const ramp = { title: "Step-free route", emoji: "♿" };
export const quay = { title: "East Quay", emoji: "📍" };
export const path = [field.name, crossings.title, quay.title];
export const update = { actor: sol.name, action: "updated", time: "12 minutes ago" } as const;
export const ferry = {
	title: "The last ferry",
	emoji: "⛴️",
	path,
	collection: field,
	change: update,
	comments: 0,
	viewers: 6,
};
export const row = {
	title: ferry.title,
	emoji: ferry.emoji,
	collection: field.name,
	change: update,
	starred: true,
	viewed: "Viewed 5 mins ago",
} satisfies DocumentSummary;
export const longTitle =
	"Which entrance to use at East Quay while the footbridge and the riverside path are closed for repairs";
export const after = "Be at the gate by 21:40. The boat leaves at 21:45.";
export const question = "Is that the last time you can board, or the time the boat leaves?";
function collectionTree(atQuay: boolean) {
	const selected = { title: ferry.title, emoji: ferry.emoji, current: true };
	return {
		...field,
		documents: [
			{
				...crossings,
				children: [
					...(atQuay ? [] : [selected]),
					{
						...quay,
						children: [...(atQuay ? [selected] : []), ramp, { title: "Low tide", draft: true }],
					},
					{ title: "West Quay", collapsed: true, children: [{ title: "Dock B" }] },
				],
			},
			{ title: "Night buses", emoji: "🚌" },
		],
	};
}
export const beforeMove = collectionTree(false);
export const afterMove = collectionTree(true);
export const trees = [
	afterMove,
	{ name: "Crew handbook", private: true, icon: "collection", color: "#9E5CF7" },
	{ name: "Route maps", icon: "🌐", color: null },
];
const origin = {
	sourceKey: "guide",
	provider: "OUTLINE",
	name: "Outline",
	host: "notes.example.org",
};
export const reference = {
	availability: "AVAILABLE",
	id: "crossing",
	kind: "docs.document",
	origin,
	noun: { one: "document", many: "documents" },
	title: ferry.title,
	state: { code: "ACTIVE", name: "Active" },
	place: {
		availability: "AVAILABLE",
		id: "notes",
		kind: "docs.collection",
		origin,
		noun: { one: "collection", many: "collections" },
		title: field.name,
	},
} satisfies NativeProps["to"];
export const evidence = {
	people: [
		{
			role: { code: "CREATOR", name: "Creator" },
			person: {
				availability: "AVAILABLE",
				id: "author",
				kind: "person",
				origin,
				noun: { one: "person", many: "people" },
				title: mira.name,
			},
		},
	],
	evidence: { kind: "passage", location: "East Quay / Last boarding", text: after },
} satisfies NativeProps["facts"];

export const excerpt = {
	to: reference,
	headings: ["East Quay", "Last boarding"],
	text: after,
	quote: "21:40",
};
