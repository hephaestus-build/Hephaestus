import { expect, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Kbd, KbdGroup, KbdSequence } from "@/components/ui/kbd";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

const meta = preview.meta({
	component: Kbd,
	subcomponents: { KbdGroup, KbdSequence },
	parameters: { layout: "centered" },
	argTypes: { children: { control: "text" } },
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

/** A chevron separates consecutive key presses. A screen reader announces their order. */
export const Sequence = meta.story({
	render: () => <KbdSequence first="G" second="A" />,
	play: async ({ canvas }) => {
		const key = canvas.getByText("G");
		const { width, height } = key.getBoundingClientRect();
		await expect(width).toBeCloseTo(height, 0);
		await expect(key.parentElement).toHaveTextContent("G then A");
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
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
