import { CircleCheckIcon, GitBranchIcon } from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Badge } from "@/components/ui/badge";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: DescriptionList,
	subcomponents: { DescriptionListRow },
	parameters: { layout: "padded" },
	argTypes: {
		variant: { control: "inline-radio", options: ["default", "compact", "stacked", "grid"] },
		size: { control: "inline-radio", options: ["default", "sm"] },
	},
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-lg">
				<Story />
			</div>
		),
	],
	args: {
		variant: "default",
		size: "default",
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

/** Short facts share a value column even when a label wraps. */
export const Compact = meta.story({
	args: {
		variant: "compact",
		size: "sm",
		children: (
			<>
				<DescriptionListRow label="Project">Atlas</DescriptionListRow>
				<DescriptionListRow label="Review started">09:14</DescriptionListRow>
			</>
		),
	},
	play: async ({ canvas }) => {
		const project = canvas.getByText("Atlas").getBoundingClientRect();
		const start = canvas.getByText("09:14").getBoundingClientRect();
		await expect(project.left).toEqual(start.left);
		await expect(project.left).toBeGreaterThan(
			canvas.getByText("Project").getBoundingClientRect().right,
		);
		await expectNoPageOverflow();
	},
});

/** Facts fill the available columns. A long branch name wraps within its pair. */
export const Grid = meta.story({
	args: { variant: "grid" },
	play: async ({ canvas }) => {
		const workspace = canvas.getByText("Workspace").getBoundingClientRect();
		const repo = canvas.getByText("Repository").getBoundingClientRect();
		const branch = canvas.getByText("Branch").getBoundingClientRect();
		await expect(workspace.top).toBe(repo.top);
		await expect(workspace.left).toBe(branch.left);
		await expect(canvas.getByText("Atlas").getBoundingClientRect().top).toBeGreaterThanOrEqual(
			workspace.bottom,
		);
		await expectNoPageOverflow();
	},
});

/** A grid inside a narrow panel collapses to a single column. */
export const NarrowGrid = meta.story({
	...NarrowPanel.input,
	args: { variant: "grid" },
	play: async ({ canvas }) => {
		const first = canvas.getByText("Atlas").getBoundingClientRect();
		const next = canvas.getByText("Repository").getBoundingClientRect();
		await expect(first.left).toBe(next.left);
		await expect(first.bottom).toBeLessThan(next.top);
		await expectNoPageOverflow();
	},
});

/** The description starts under the term. The icon is decorative. */
export const Stacked = meta.story({
	args: {
		variant: "stacked",
		children: (
			<>
				<DescriptionListRow label="Branch" icon={<GitBranchIcon />}>
					feature/account-settings
				</DescriptionListRow>
				<DescriptionListRow label="Checks" icon={<CircleCheckIcon />}>
					All checks passed.
				</DescriptionListRow>
			</>
		),
	},
	play: async ({ canvas }) => {
		const label = canvas.getByText("Branch");
		const icon = label.querySelector("span");
		if (!icon) {
			throw new Error("Missing branch icon.");
		}
		await expect(icon).toHaveAttribute("aria-hidden", "true");
		const value = canvas.getByText("feature/account-settings").getBoundingClientRect();
		await expect(value.top).toBeGreaterThanOrEqual(label.getBoundingClientRect().bottom);
		await expect(value.left).toBeGreaterThan(icon.getBoundingClientRect().right);
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...NarrowPanel.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
