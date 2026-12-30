import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/github/components/Mark";

export const adapter = {
	provider: "GITHUB",
	scopeKind: "scm.repository",
	name: "GitHub",
	mark: Mark,
	change: { one: "pull request", many: "pull requests" },
	order: 0,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
