import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/gitlab/components/Mark";

export const adapter = {
	provider: "GITLAB",
	scopeKind: "scm.project",
	name: "GitLab",
	mark: Mark,
	change: { one: "merge request", many: "merge requests" },
	order: 1,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
