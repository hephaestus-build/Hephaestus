import { CircleCheckIcon, GitBranchIcon } from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Badge } from "@/components/ui/badge";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: DescriptionList,
	subcomponents: { DescriptionListRow },
	tags: ["autodocs"],
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-lg">
				<Story />
			</div>
		),
	],
	args: {
		children: (
			<>
				<DescriptionListRow label="Workspace">Atlas</DescriptionListRow>
				<DescriptionListRow label="Repository">atlas/dashboard</DescriptionListRow>
				<DescriptionListRow label="Branch">
					<span className="flex items-baseline gap-1.5 font-mono text-xs">
						<GitBranchIcon
							aria-hidden
							className="mt-0.5 size-3.5 shrink-0 self-start text-muted-foreground"
						/>
						<span>feature/preserve-unsaved-changes-when-a-session-expires</span>
					</span>
				</DescriptionListRow>
				<DescriptionListRow label="Unit tests">
					<Badge variant="success">
						<CircleCheckIcon aria-hidden />
						Passed
					</Badge>
				</DescriptionListRow>
			</>
		),
	},
});

/** The values share one column, even when a branch name wraps. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const label = canvas.getByText("Workspace");
		const workspace = canvas.getByText("Atlas");
		const branch = canvas.getByText(/^feature\//u).closest("dd");
		if (!branch) {
			throw new Error("Branch is missing its definition.");
		}
		await expect(canvas.getAllByRole("term")).toHaveLength(4);
		await expect(canvas.getAllByRole("definition")).toHaveLength(4);
		await expect(workspace.getBoundingClientRect().left).toBeGreaterThan(
			label.getBoundingClientRect().right,
		);
		await expect(workspace.getBoundingClientRect().left).toEqual(
			branch.getBoundingClientRect().left,
		);
	},
});

/** A narrow sheet stacks each pair even on a large display. */
export const NarrowPanel = meta.story({
	render: (args) => (
		<div className="max-w-64">
			<DescriptionList {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		const term = canvas.getByText("Branch");
		const value = canvas.getByText(/^feature\//u);
		await expect(value.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			term.getBoundingClientRect().bottom,
		);
		await expect(value.scrollWidth).toBeLessThanOrEqual(value.clientWidth + 1);
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...NarrowPanel.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
