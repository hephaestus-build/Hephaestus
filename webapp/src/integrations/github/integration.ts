import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/github/components/Mark";
import { people } from "./people";
import { pullRequest, repository, team } from "./vocabulary";

export const adapter = {
	activityMeasures: [
		{ kind: "scm.pull_request", label: "Pull requests", state: "OPEN" },
		{ kind: "scm.pull_request_review", label: "Reviews" },
		{ kind: "scm.issue", label: "Issues", state: "OPEN" },
	],
	people,
	provider: "GITHUB",
	publicHost: "github.com",
	scopeKind: "scm.repository",
	name: "GitHub",
	mark: Mark,
	nouns: new Map([
		["scm.team", team],
		["scm.pull_request", pullRequest],
		["scm.repository", repository],
	]),
	order: 0,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
