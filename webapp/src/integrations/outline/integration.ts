import type { LibraryAdapter } from "@/integrations/define-integration";
import { columns } from "@/integrations/items/work-columns";
import { people } from "./people";
import { tool } from "./tool";
import { activityNouns } from "./vocabulary";

export const adapter = {
	...tool,
	people,
	item: async (path, signal) => {
		const { readDocument } = await import("./items/document/read-document");
		return readDocument(path, signal);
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
	hideState: (kind, code) => kind === "docs.document" && code === "ACTIVE",
	scopeKind: "docs.collection",
	places: "Collections",
} satisfies LibraryAdapter;
