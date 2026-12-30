import type { WorkColumn } from "@/integrations/define-integration";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";

// The registry loads these declarations before the views. The cell supplies links and time formatting.
export const columns = {
	title: (label: string): WorkColumn => ({ key: "title", label, render: ({ title }) => title() }),
	author: (label: string): WorkColumn => ({
		key: "author",
		label,
		render: ({ people }) => people("author"),
	}),
	assignee: { key: "assignee", label: "Assignees", render: ({ people }) => people("assignee") },
	reviewer: { key: "reviewer", label: "Reviewers", render: ({ people }) => people("reviewer") },
	comments: {
		key: "comments",
		label: "Comments",
		render: ({ item }) =>
			item.commentCount === undefined ? null : formatNumber(item.commentCount),
	},
	milestone: {
		key: "milestone",
		label: "Milestone",
		render: ({ item }) =>
			hasText(item.milestone) ? <bdi className="wrap-anywhere">{item.milestone}</bdi> : null,
	},
	opened: { key: "opened", label: "Started", render: ({ item, time }) => time(item.openedAt) },
	updated: (label: string): WorkColumn => ({
		key: "updated",
		label,
		render: ({ item, time }) => time(item.lastEventAt),
	}),
} satisfies Record<string, WorkColumn | ((label: string) => WorkColumn)>;
