import type { WorkColumn } from "@/domain/integrations/contract/define-integration";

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
	opened: { key: "opened", label: "Started", render: ({ item, time }) => time(item.openedAt) },
	updated: (label: string): WorkColumn => ({
		key: "updated",
		label,
		render: ({ item, time }) => time(item.lastEventAt),
	}),
} satisfies Record<string, WorkColumn | ((label: string) => WorkColumn)>;
