import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/github/components/Mark";

export const adapter = {
	provider: "GITHUB",
	name: "GitHub",
	mark: Mark,
	order: 0,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
