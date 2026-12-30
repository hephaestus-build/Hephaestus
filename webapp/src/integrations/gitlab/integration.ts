import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/gitlab/components/Mark";
import { filePartLabel } from "@/integrations/items/file-part";
import { people } from "./people";
import { mergeRequest, project, group } from "./vocabulary";

export const adapter = {
	people,
	reviewSections: {
		requests: "Review requested",
		changes: "Changes requested",
		failed: "Failed pipelines",
	},
	partLabel: (anchor, { gitlab }) =>
		filePartLabel(anchor, gitlab?.work.type === "PULL_REQUEST" ? gitlab.changes : undefined),
	activityMeasures: [
		{
			kind: "scm.pull_request",
			label: "Merge requests",
			columns: [
				{ key: "title", label: "Merge request" },
				{ key: "author", label: "Author" },
				{ key: "assignee", label: "Assignees" },
				{ key: "reviewer", label: "Reviewers" },
				{ key: "comments", label: "Comments" },
				{ key: "updated", label: "Updated" },
			],
			state: "OPEN",
		},
		{ kind: "scm.pull_request_review", label: "Approvals", state: "APPROVED" },
		{
			kind: "scm.issue",
			label: "Issues",
			columns: [
				{ key: "title", label: "Issue" },
				{ key: "author", label: "Author" },
				{ key: "assignee", label: "Assignees" },
				{ key: "milestone", label: "Milestone" },
				{ key: "comments", label: "Comments" },
				{ key: "updated", label: "Updated" },
			],
			state: "OPEN",
		},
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
