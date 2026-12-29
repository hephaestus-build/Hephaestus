export const examples = [
	{
		item: {
			id: "checklist",
			label: "Outline",
			kind: "docs.document",
			provider: "OUTLINE",
			title: "Release checklist",
		},
		workflow: "Document review",
		practices: ["Explain the decision", "Name the owner"],
		result: "The checklist says why the release needs a second approval.",
		seconds: 95,
		previous: { time: "1 min running", usage: "1 call · 1,622 tokens", cost: "$0.007" },
	},
	{
		item: {
			id: "handoff",
			label: "Slack",
			kind: "chat.thread",
			provider: "SLACK",
			title: "#launch · Friday handoff",
		},
		workflow: "Conversation review",
		practices: ["Summarize the decision", "Agree on a next step"],
		result: "The thread ends with a summary of the release date and who agreed to it.",
		seconds: 48,
		previous: { time: "29 s running", usage: "1 call · 804 tokens", cost: "$0.003" },
	},
] as const;
