import { CopyIcon } from "lucide-react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Tooltip,
	subcomponents: { TooltipTrigger, TooltipContent },
	tags: ["autodocs"],
	parameters: { layout: "centered" },
	args: { onOpenChange: fn() },
	render: (args) => (
		<Tooltip {...args}>
			<TooltipTrigger render={<Button variant="outline" />}>Copy link</TooltipTrigger>
			<TooltipContent>Only workspace members can open this link.</TooltipContent>
		</Tooltip>
	),
});

/** Keyboard focus reveals the description. Escape hides it without moving focus. */
export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("button", { name: "Copy link" });
		await userEvent.tab();
		const tip = await screen.findByRole("tooltip");
		await expect(trigger).toHaveAccessibleDescription("Only workspace members can open this link.");
		await expect(tip).toHaveAttribute("data-open");
		await expect(args.onOpenChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "trigger-focus" }),
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("tooltip")).toBeNull());
		await expect(trigger).toHaveFocus();
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "escape-key" }),
		);
	},
});

/** A pointer can reveal the hint without pressing the button. */
export const Hover = meta.story({
	args: { delay: 0, type: "description" },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.hover(canvas.getByRole("button", { name: "Copy link" }));
		await expect(await screen.findByRole("tooltip")).toHaveTextContent(
			"Only workspace members can open this link.",
		);
		await expect(args.onOpenChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "trigger-hover" }),
		);
	},
});

/** The tooltip names an icon button even before focus reaches it. */
export const IconLabel = meta.story({
	args: { type: "label" },
	render: (args) => (
		<Tooltip {...args}>
			<TooltipTrigger render={<Button variant="outline" size="icon" />}>
				<CopyIcon aria-hidden="true" />
			</TooltipTrigger>
			<TooltipContent side="bottom">Copy link</TooltipContent>
		</Tooltip>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = await canvas.findByRole("button", { name: "Copy link" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await expect(await screen.findByRole("tooltip")).toHaveTextContent("Copy link");
	},
});

/** Disabling the hint leaves the control in the tab order. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Copy link" })).toHaveFocus();
		await expect(screen.queryByRole("tooltip")).toBeNull();
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

/** A press opens a hint on touch screens and a second press dismisses it. */
export const ToggleOnPress = meta.story({
	args: { toggleable: true },
	render: (args) => (
		<Tooltip {...args}>
			<TooltipTrigger render={<Button variant="outline" />}>Who can open this?</TooltipTrigger>
			<TooltipContent>Workspace members</TooltipContent>
		</Tooltip>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Who can open this?" });
		await userEvent.click(trigger);
		await expect(await screen.findByRole("tooltip")).toBeVisible();
		await userEvent.click(trigger);
		await waitFor(async () => expect(screen.queryByRole("tooltip")).toBeNull());
	},
});

/** The hint remains visible against a dark background. */
export const DarkMode = meta.story({ ...Hover.input, globals: { theme: "dark" } });

/** The description wraps inside a narrow viewport. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ userEvent }) => {
		await userEvent.tab();
		await expect(await screen.findByRole("tooltip")).toBeVisible();
		await expectNoPageOverflow();
	},
});
