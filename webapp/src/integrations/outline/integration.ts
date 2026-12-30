import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark as OutlineIcon } from "@/integrations/outline/components/Mark";
import { contents } from "./components/passages";
import { people } from "./people";

export const activityNouns = {
	PUBLISHED: { one: "document publication", many: "document publications" },
	REVISED: { one: "revision", many: "revisions" },
};

export const adapter = {
	people,
	partLabel(anchor, { outline }) {
		return (
			contents(outline?.text ?? "").find(({ words }) => anchor === `passage:${words}`)?.words ??
			null
		);
	},
	activityMeasures: [
		{
			kind: "docs.document",
			label: "Documents",
			columns: [
				{ key: "title", label: "Document" },
				{ key: "author", label: "Author" },
				{ key: "updated", label: "Updated" },
			],
		},
	],
	activityNouns: new Map(Object.entries(activityNouns)),
	provider: "OUTLINE",
	hideState: (kind, code) => kind === "docs.document" && code === "ACTIVE",
	scopeKind: "docs.collection",
	places: "Collections",
	name: "Outline",
	mark: OutlineIcon,
	order: 3,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
