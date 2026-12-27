import { expect, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Kbd, KbdGroup } from "@/components/ui/kbd";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

const meta = preview.meta({
	component: Kbd,
	subcomponents: { KbdGroup },
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { children: "⌘B" },
});

/** One key, driven by the controls panel. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("⌘B").tagName).toBe("KBD");
	},
});

/** A chord of several keys reads as one shortcut. */
export const Group = meta.story({
	render: (args) => (
		<KbdGroup>
			<Kbd>Ctrl</Kbd>
			<Kbd {...args} />
		</KbdGroup>
	),
	args: { children: "B" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ctrl").closest("[data-slot=kbd-group]")).toBe(
			canvas.getByText("B").closest("[data-slot=kbd-group]"),
		);
	},
});

/** Two presses in a row say “then”, so nobody holds both keys. A lone letter keeps a square cap. */
export const Sequence = meta.story({
	args: { children: "G" },
	render: (args) => (
		<dl className="flex items-center gap-6 text-sm">
			<dt>Go to Activity</dt>
			<dd className="flex items-center gap-1 text-xs text-muted-foreground">
				<Kbd {...args} /> then <Kbd>A</Kbd>
			</dd>
		</dl>
	),
	play: async ({ canvas }) => {
		const { width, height } = canvas.getByText("G").getBoundingClientRect();
		await expect(width).toBeCloseTo(height, 0);
	},
});

/** The sidebar toggle's tooltip names the action and then the key. */
export const InTooltip = meta.story({
	render: (args) => (
		<Tooltip>
			<TooltipTrigger render={<Button variant="outline" aria-keyshortcuts="Control+B Meta+B" />}>
				Toggle sidebar
			</TooltipTrigger>
			<TooltipContent side="bottom">
				<span className="flex items-center gap-2">
					Toggle sidebar <Kbd {...args} />
				</span>
			</TooltipContent>
		</Tooltip>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Toggle sidebar" })).toHaveFocus();
		const key = await screen.findByText("⌘B");
		await expect(key.closest("[data-slot=tooltip-content]")).not.toBeNull();
		await waitFor(async () => {
			await expect(key).toBeVisible();
		});
	},
});

export const DarkMode = meta.story({
	...Group.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
