import preview from "#.storybook/preview";

import { LabelBadge } from "./LabelBadge";

const meta = preview.meta({
	component: LabelBadge,
	tags: ["autodocs"],
	parameters: {
		layout: "centered",
	},
});

export const Bug = meta.story({
	args: {
		label: "bug",
		color: "d73a4a",
	},
});

export const Enhancement = meta.story({
	args: {
		label: "enhancement",
		color: "a2eeef",
	},
});

export const Documentation = meta.story({
	args: {
		label: "documentation",
		color: "0075ca",
	},
});

export const GoodFirstIssue = meta.story({
	args: {
		label: "good first issue",
		color: "7057ff",
	},
});

export const MultipleBadges = meta.story({
	args: {
		label: "bug",
		color: "d73a4a",
	},
	render: (args) => (
		<div className="flex max-w-[600px] flex-wrap gap-2">
			<LabelBadge {...args} />
			<LabelBadge label="enhancement" color="a2eeef" />
			<LabelBadge label="documentation" color="0075ca" />
			<LabelBadge label="good first issue" color="7057ff" />
			<LabelBadge label="help wanted" color="008672" />
			<LabelBadge label="priority: critical" color="ff0000" />
			<LabelBadge label="priority: high" color="ff8800" />
			<LabelBadge label="priority: medium" color="ffcc00" />
			<LabelBadge label="priority: low" color="c2e0c6" />
			<LabelBadge label="status: in progress" color="9e6a03" />
			<LabelBadge label="status: completed" color="0e8a16" />
		</div>
	),
});
