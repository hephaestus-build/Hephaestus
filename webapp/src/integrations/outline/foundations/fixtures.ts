import type { NativeProps } from "@/integrations/native";
import type { Person } from "@/integrations/outline/components/Avatar";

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
export const longTitle =
	"Which entrance to use at East Quay while the footbridge and the riverside path are closed for repairs";
export const after = "Be at the gate by 21:40. The boat leaves at 21:45.";
export const question = "Is that the last time you can board, or the time the boat leaves?";
const origin = {
	sourceKey: "guide",
	provider: "OUTLINE",
	name: "Outline",
	host: "notes.example.org",
};
export const reference = {
	availability: "AVAILABLE",
	id: "crossing",
	kind: "outline.document",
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
