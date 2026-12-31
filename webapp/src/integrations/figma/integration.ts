import type { LibraryAdapter } from "@/integrations/define-integration";
import { columns } from "@/integrations/items/work-columns";
import { tool } from "./tool";
import { activityNouns } from "./vocabulary";

export const adapter = {
	...tool,
	workPage: "boards",
	item: async (path, signal) => {
		const { readBoard } = await import("./items/board/read-board");
		return readBoard(path, signal);
	},
	activityMeasures: [
		{
			key: "figma.board",
			kind: "design.board",
			states: [],
			label: "Boards",
			columns: [
				columns.title("Board"),
				columns.author("Submitted by"),
				columns.updated("Last change"),
			],
		},
	],
	activityNouns: new Map(Object.entries(activityNouns)),
	openIn: (kind) => (kind === "design.board" ? "FigJam" : undefined),
	scopeKind: "design.board",
	places: "Projects",
} satisfies LibraryAdapter;
