import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/github/components/Mark";
import { filePartLabel } from "@/integrations/items/file-part";
import { people } from "./people";
import { pullRequest, repository, team } from "./vocabulary";

export const adapter = {
	people,
	partLabel: (anchor, { github }) =>
		filePartLabel(anchor, github?.work.type === "PULL_REQUEST" ? github.changes : undefined),
	activityMeasures: [
		{ kind: "scm.pull_request", label: "Pull requests", state: "OPEN" },
		{ kind: "scm.pull_request_review", label: "Reviews" },
		{ kind: "scm.issue", label: "Issues", state: "OPEN" },
	],
	provider: "GITHUB",
	publicHost: "github.com",
	scopeKind: "scm.repository",
	places: "Repositories",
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
