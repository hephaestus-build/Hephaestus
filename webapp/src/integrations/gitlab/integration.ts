import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/gitlab/components/Mark";

export const adapter = {
	provider: "GITLAB",
	name: "GitLab",
	mark: Mark,
	order: 1,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
