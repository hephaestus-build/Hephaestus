import {
	nativeViews,
	type LibraryAdapter,
} from "@/domain/integrations/contract/define-integration";
import { filePartLabel } from "@/domain/items/file-part";
import { columns } from "@/domain/items/work-columns";
import { tool } from "./tool";

export const adapter = {
	...tool,
	...nativeViews(async () => import("@/integrations/gitlab/components/Preview")),
	partLabel: (anchor, { gitlab }) =>
		filePartLabel(anchor, gitlab?.work.type === "PULL_REQUEST" ? gitlab.changes : undefined),
	activityMeasures: [
		{
			key: "gitlab.merge_request",
			kind: "gitlab.merge_request",
			common: "change",
			states: ["OPEN", "DRAFT", "MERGED", "CLOSED"],
			label: "Merge requests",
			columns: [
				columns.title("Merge request"),
				columns.author("Author"),
				columns.assignee,
				columns.reviewer,
				columns.updated("Updated"),
			],
		},
		{
			key: "gitlab.approval",
			kind: "gitlab.approval",
			common: "review",
			states: ["APPROVED"],
			label: "Approvals",
		},
		{
			key: "gitlab.issue",
			kind: "gitlab.work_item",
			common: "issue",
			states: ["OPEN", "CLOSED"],
			label: "Issues",
			columns: [
				columns.title("Issue"),
				columns.author("Author"),
				columns.assignee,
				columns.updated("Updated"),
			],
		},
	],
	scopeKind: "gitlab.project",
	places: "Projects",
	workFilters: ["project", "group"],
} satisfies LibraryAdapter;
