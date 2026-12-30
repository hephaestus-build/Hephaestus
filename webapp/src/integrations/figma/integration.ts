import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/figma/components/Mark";

export const activityNouns = {
	SUBMITTED: { one: "board submission", many: "board submissions" },
};

export const adapter = {
	activityMeasures: [{ kind: "design.board", label: "Boards" }],
	activityNouns: new Map(Object.entries(activityNouns)),
	provider: "FIGMA",
	openIn: (kind) => (kind === "design.board" ? "FigJam" : undefined),
	scopeKind: "design.board",
	name: "Figma",
	generalSettings: ["FigJam", "board reviews"],
	mark: Mark,
	order: 4,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
