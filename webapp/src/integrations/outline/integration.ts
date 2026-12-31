import type { LibraryAdapter } from "@/integrations/define-integration";
import { columns } from "@/integrations/items/work-columns";
import { contents } from "./components/passages";
import { people } from "./people";
import { tool } from "./tool";
import { activityNouns } from "./vocabulary";

export const adapter = {
	...tool,
	people,
	partLabel(anchor, { outline }) {
		return (
			contents(outline?.text ?? "").find(({ words }) => anchor === `passage:${words}`)?.words ??
			null
		);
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
