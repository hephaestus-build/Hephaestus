import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { columns } from "@/integrations/items/work-columns";
import { boardPart } from "./board-part";
import { tool } from "./tool";

export const activityNouns = {
	SUBMITTED: { one: "board submission", many: "board submissions" },
};

export const adapter = {
	...tool,
	partLabel(anchor, { figma }) {
		const part = figma && boardPart(anchor, figma);
		return part ? (part.sticky?.text.slice(0, 48) ?? part.section.title ?? "Section") : null;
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
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
