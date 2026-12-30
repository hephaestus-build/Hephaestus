import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/github/components/Mark";
import { filePartLabel } from "@/integrations/items/file-part";
import { people } from "./people";
import { pullRequest, repository, team } from "./vocabulary";

export const adapter = {
	people,
	reviewSections: {
		requests: "Review requested",
		changes: "Changes requested",
		failed: "Checks failing",
	},
	partLabel: (anchor, { github }) =>
		filePartLabel(anchor, github?.work.type === "PULL_REQUEST" ? github.changes : undefined),
	activityMeasures: [
		{
			kind: "scm.pull_request",
			label: "Pull requests",
			columns: [
				{ key: "title", label: "Pull request" },
				{ key: "author", label: "Author" },
				{ key: "reviewer", label: "Reviewers" },
				{ key: "comments", label: "Comments" },
				{ key: "updated", label: "Updated" },
			],
			state: "OPEN",
		},
		{ kind: "scm.pull_request_review", label: "Reviews" },
		{
			kind: "scm.issue",
			label: "Issues",
			columns: [
				{ key: "title", label: "Issue" },
				{ key: "assignee", label: "Assignees" },
				{ key: "milestone", label: "Milestone" },
				{ key: "comments", label: "Comments" },
				{ key: "updated", label: "Updated" },
			],
			state: "OPEN",
		},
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
