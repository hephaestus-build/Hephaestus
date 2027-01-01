import {
	nativeViews,
	type LibraryAdapter,
} from "@/domain/integrations/contract/define-integration";
import { filePartLabel } from "@/domain/items/file-part";
import { columns } from "@/domain/items/work-columns";
import { tool } from "./tool";

export const adapter = {
	...tool,
	...nativeViews(async () => import("@/integrations/github/components/Preview")),
	partLabel: (anchor, { github }) =>
		filePartLabel(anchor, github?.work.type === "PULL_REQUEST" ? github.changes : undefined),
	activityMeasures: [
		{
			key: "github.pull_request",
			kind: "github.pull_request",
			common: "change",
			states: ["OPEN", "DRAFT", "CLOSED", "MERGED"],
			label: "Pull requests",
			columns: [
				columns.title("Pull request"),
				columns.author("Author"),
				columns.reviewer,
				columns.updated("Updated"),
			],
		},
		{
			key: "github.pull_request_review",
			kind: "github.pull_request_review",
			common: "review",
			states: ["REQUESTED", "CHANGES_REQUESTED", "APPROVED", "COMMENTED", "PENDING", "DISMISSED"],
			label: "Reviews",
		},
		{
			key: "github.issue",
			kind: "github.issue",
			common: "issue",
			states: ["OPEN", "CLOSED"],
			label: "Issues",
			columns: [columns.title("Issue"), columns.assignee, columns.updated("Updated")],
		},
	],
	scopeKind: "github.repository",
	places: "Repositories",
	workFilters: ["repository", "team"],
} satisfies LibraryAdapter;
