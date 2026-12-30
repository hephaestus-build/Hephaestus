import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/gitlab/components/Mark";
import { filePartLabel } from "@/integrations/items/file-part";
import { people } from "./people";
import { mergeRequest, project, group } from "./vocabulary";

export const adapter = {
	people,
	partLabel: (anchor, { gitlab }) =>
		filePartLabel(anchor, gitlab?.work.type === "PULL_REQUEST" ? gitlab.changes : undefined),
	activityMeasures: [
		{ kind: "scm.pull_request", label: "Merge requests", state: "OPEN" },
		{ kind: "scm.pull_request_review", label: "Approvals", state: "APPROVED" },
		{ kind: "scm.issue", label: "Issues", state: "OPEN" },
	],
	provider: "GITLAB",
	publicHost: "gitlab.com",
	scopeKind: "scm.project",
	places: "Projects",
	name: "GitLab",
	mark: Mark,
	nouns: new Map([
		["scm.team", group],
		["scm.pull_request", mergeRequest],
		["scm.repository", project],
	]),
	order: 1,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
