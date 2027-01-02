import {
	nativeViews,
	type LibraryAdapter,
} from "@/domain/integrations/contract/define-integration";
import { columns } from "@/domain/items/work-columns";
import { activityNouns } from "./declaration/vocabulary";
import { tool } from "./tool";

export const adapter = {
	...tool,
	...nativeViews(async () => import("@/integrations/figma/items/board/Preview")),
	workPage: "boards",
	activityMeasures: [
		{
			kind: "figma.file",
			states: [],
			label: "Designs",
			columns: [columns.title("File"), columns.updated("Last change")],
		},
		{
			kind: "figma.board",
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
	openIn: (kind) => (kind === "figma.board" ? "FigJam" : "Figma"),
	scopeKind: "figma.file",
	places: "Folders",
} satisfies LibraryAdapter;
