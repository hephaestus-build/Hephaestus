import { lazy } from "react";
import {
	nativeViews,
	type LibraryAdapter,
} from "@/domain/integrations/contract/define-integration";
import { columns } from "@/domain/items/work-columns";
import { activityNouns } from "./declaration/vocabulary";
import { designLink } from "./design-link";
import { tool } from "./tool";

export const adapter = {
	...tool,
	...nativeViews(async () => import("@/integrations/figma/items/board/Preview")),
	workPage: "boards",
	workLink: designLink,
	memberAccess: {
		Panel: lazy(async () => import("./FigmaAccess")),
		finish: async (params) => {
			const { finishAccess } = await import("./access");
			return finishAccess(params);
		},
	},
	item: async (path, signal, type) => {
		if (type === "figma.file") {
			const { readFile } = await import("./items/file/read-file");
			return readFile(path, signal);
		}
		const { readBoard } = await import("./items/board/read-board");
		return readBoard(path, signal);
	},
	activityMeasures: [
		{
			key: "figma.file",
			kind: "figma.file",
			states: [],
			label: "Designs",
			columns: [columns.title("File"), columns.updated("Last change")],
		},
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
	openIn: (kind) => (kind === "design.board" ? "FigJam" : "Figma"),
	scopeKind: "figma.file",
	places: "Folders",
} satisfies LibraryAdapter;
