import { getOutlineDocumentQueryKey } from "@/api/@tanstack/react-query.gen";
import { getOutlineDocument } from "@/api/sdk.gen";
import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { columns } from "@/integrations/items/work-columns";
import { Mark as OutlineIcon } from "@/integrations/outline/components/Mark";
import { people } from "./people";

export const activityNouns = {
	PUBLISHED: { one: "document publication", many: "document publications" },
	REVISED: { one: "revision", many: "revisions" },
};

export const adapter = {
	people,
	item: {
		queryKey: (path) => getOutlineDocumentQueryKey({ path }),
		async read(path, signal) {
			const [{ data }, { ownDocument }] = await Promise.all([
				getOutlineDocument({ path, signal, throwOnError: true }),
				import("./items/document/own-document"),
			]);
			return ownDocument(data);
		},
	},
	activityMeasures: [
		{
			key: "outline.document",
			kind: "docs.document",
			states: ["ACTIVE", "ARCHIVED"],
			label: "Documents",
			columns: [columns.title("Document"), columns.author("Author"), columns.updated("Updated")],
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
