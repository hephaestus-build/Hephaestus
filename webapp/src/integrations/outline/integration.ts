import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark as OutlineIcon } from "@/integrations/outline/components/Mark";
import { people } from "./people";

export const activityNouns = {
	PUBLISHED: { one: "document publication", many: "document publications" },
	REVISED: { one: "revision", many: "revisions" },
};

export const adapter = {
	activityMeasures: [{ kind: "docs.document", label: "Documents" }],
	activityNouns: new Map(Object.entries(activityNouns)),
	people,
	provider: "OUTLINE",
	hideState: (kind, code) => kind === "docs.document" && code === "ACTIVE",
	scopeKind: "docs.collection",
	name: "Outline",
	mark: OutlineIcon,
	order: 3,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
