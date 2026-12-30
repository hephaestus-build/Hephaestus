import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { filePartLabel } from "@/integrations/items/file-part";
import { columns } from "@/integrations/items/work-columns";
import { people } from "./people";
import { tool } from "./tool";

export const adapter = {
	...tool,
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
			key: "github.pull_request",
			kind: "scm.pull_request",
			states: ["OPEN", "DRAFT", "CLOSED", "MERGED"],
			label: "Pull requests",
			columns: [
				columns.title("Pull request"),
				columns.author("Author"),
				columns.reviewer,
				columns.comments,
				columns.updated("Updated"),
			],
		},
		{
			key: "github.pull_request_review",
			kind: "scm.pull_request_review",
			states: ["REQUESTED", "CHANGES_REQUESTED", "APPROVED", "COMMENTED", "PENDING", "DISMISSED"],
			label: "Reviews",
		},
		{
			key: "github.issue",
			kind: "scm.issue",
			states: ["OPEN", "CLOSED"],
			label: "Issues",
			columns: [
				columns.title("Issue"),
				columns.assignee,
				columns.milestone,
				columns.comments,
				columns.updated("Updated"),
			],
		},
	],
	scopeKind: "scm.repository",
	places: "Repositories",
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
