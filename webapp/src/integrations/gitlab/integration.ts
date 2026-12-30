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
		failed: "Failed pipelines",
	},
	partLabel: (anchor, { gitlab }) =>
		filePartLabel(anchor, gitlab?.work.type === "PULL_REQUEST" ? gitlab.changes : undefined),
	activityMeasures: [
		{
			key: "gitlab.merge_request",
			kind: "scm.pull_request",
			states: ["OPEN", "DRAFT", "MERGED", "CLOSED"],
			label: "Merge requests",
			columns: [
				columns.title("Merge request"),
				columns.author("Author"),
				columns.assignee,
				columns.reviewer,
				columns.comments,
				columns.updated("Updated"),
			],
		},
		{
			key: "gitlab.approval",
			kind: "scm.pull_request_review",
			states: ["APPROVED"],
			label: "Approvals",
		},
		{
			key: "gitlab.issue",
			kind: "scm.issue",
			states: ["OPEN", "CLOSED"],
			label: "Issues",
			columns: [
				columns.title("Issue"),
				columns.author("Author"),
				columns.assignee,
				columns.milestone,
				columns.comments,
				columns.updated("Updated"),
			],
		},
	],
	scopeKind: "scm.project",
	places: "Projects",
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
