import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import { LabelBadge } from "./LabelBadge";

function label(title: string, color: string) {
	return {
		reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: title, title }),
		color,
	};
}

const meta = preview.meta({
	component: LabelBadge,
	parameters: {
		layout: "centered",
	},
});

export const Bug = meta.story({
	args: {
		label: label("bug", "d73a4a"),
	},
});

export const Enhancement = meta.story({
	args: {
		label: label("enhancement", "a2eeef"),
	},
});

export const Documentation = meta.story({
	args: {
		label: label("documentation", "0075ca"),
	},
});

export const GoodFirstIssue = meta.story({
	args: {
		label: label("good first issue", "7057ff"),
	},
});

export const MultipleBadges = meta.story({
	args: {
		label: label("bug", "d73a4a"),
	},
	render: (args) => (
		<div className="flex max-w-[600px] flex-wrap gap-2">
			<LabelBadge {...args} />
			<LabelBadge label={label("enhancement", "a2eeef")} />
			<LabelBadge label={label("documentation", "0075ca")} />
			<LabelBadge label={label("good first issue", "7057ff")} />
			<LabelBadge label={label("help wanted", "008672")} />
			<LabelBadge label={label("priority: critical", "ff0000")} />
			<LabelBadge label={label("priority: high", "ff8800")} />
			<LabelBadge label={label("priority: medium", "ffcc00")} />
			<LabelBadge label={label("priority: low", "c2e0c6")} />
			<LabelBadge label={label("status: in progress", "9e6a03")} />
			<LabelBadge label={label("status: completed", "0e8a16")} />
		</div>
	),
});
