import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark as OutlineIcon } from "@/integrations/outline/components/Mark";

export const adapter = {
	activityMeasures: [{ kind: "docs.document", label: "Documents" }],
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
