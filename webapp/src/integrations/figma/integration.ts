import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/figma/components/Mark";
import { columns } from "@/integrations/items/work-columns";
import { boardPart } from "./board-part";

export const activityNouns = {
	SUBMITTED: { one: "board submission", many: "board submissions" },
};

export const adapter = {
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
	provider: "FIGMA",
	openIn: (kind) => (kind === "design.board" ? "FigJam" : undefined),
	scopeKind: "design.board",
	places: "Projects",
	name: "Figma",
	generalSettings: ["FigJam", "board reviews"],
	mark: Mark,
	order: 4,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
