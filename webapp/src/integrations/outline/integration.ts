import {
	nativeViews,
	type LibraryAdapter,
} from "@/domain/integrations/contract/define-integration";
import { columns } from "@/domain/items/work-columns";
import { activityNouns } from "./declaration/vocabulary";
import { tool } from "./tool";

export const adapter = {
	...tool,
	...nativeViews(async () => import("@/integrations/outline/items/document/Preview")),
	workPage: "documents",
	item: async (path, signal) => {
		const { readDocument } = await import("./items/document/read-document");
		return readDocument(path, signal);
	},
	activityMeasures: [
		{
			key: "outline.document",
			kind: "outline.document",
			states: ["ACTIVE", "ARCHIVED"],
			label: "Documents",
			columns: [columns.title("Document"), columns.author("Author"), columns.updated("Updated")],
		},
	],
	activityNouns: new Map(Object.entries(activityNouns)),
	scopeKind: "docs.collection",
	places: "Collections",
} satisfies LibraryAdapter;
