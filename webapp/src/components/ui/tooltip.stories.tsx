import { CopyIcon, PanelLeftIcon } from "lucide-react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipShortcut, TooltipTrigger } from "@/components/ui/tooltip";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";

const meta = preview.meta({
	component: Tooltip,
	subcomponents: { TooltipTrigger, TooltipContent, TooltipShortcut },
	argTypes: {
		delay: {
			control: { type: "range", min: 0, max: 1000, step: 50 },
			description:
				"Time in milliseconds before hover opens the hint. Keyboard focus opens it immediately.",
		},
		closeDelay: {
			control: { type: "range", min: 0, max: 500, step: 50 },
			description: "Time in milliseconds after the pointer leaves the hint and trigger.",
		},
	},
	parameters: { controls: { include: ["delay", "closeDelay", "disabled"] }, layout: "centered" },
	args: { delay: 600, closeDelay: 0, disabled: false, onOpenChange: fn() },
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
	parameters: { controls: { include: ["delay", "closeDelay"] } },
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

/**
 * One `shortcut` draws the key cap and sets `aria-keyshortcuts`. The cap stays out of the button's
 * name, so a screen reader hears the keys once.
 */
export const Shortcut = meta.story({
	parameters: { controls: { include: ["delay", "closeDelay"] } },
	args: { type: "label", shortcut: "mod+b" },
	render: (args) => (
		<Tooltip {...args}>
			<TooltipTrigger render={<Button variant="outline" size="icon" />}>
				<PanelLeftIcon aria-hidden="true" />
			</TooltipTrigger>
			<TooltipContent side="bottom">
				Toggle sidebar
				<TooltipShortcut />
			</TooltipContent>
		</Tooltip>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = await canvas.findByRole("button", { name: "Toggle sidebar" });
		await expect(trigger).toHaveAttribute(
			"aria-keyshortcuts",
			expect.stringMatching(/^(?:Control|Meta)\+B$/u),
		);
		await userEvent.tab();
		const hint = await screen.findByRole("tooltip");
		const key = hint.querySelector<HTMLElement>("kbd");
		await expect(key).toHaveAttribute("aria-hidden", "true");
		await expect(key).toHaveTextContent(/^\W*(?:⌘|Ctrl\+)B\W*$/u);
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

/** A press opens the hint and a second press dismisses it. */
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

/** The hint and its key cap stay legible when the surface inverts. */
export const DarkMode = meta.story({
	...Shortcut.input,
	globals: { theme: "dark" },
});

/** The description wraps inside a narrow viewport. */
export const Reflow = meta.story({
	render: (args) => (
		<Tooltip {...args}>
			<TooltipTrigger render={<Button variant="outline" />}>Repository</TooltipTrigger>
			<TooltipContent>
				workspace-invitation-and-membership-notification-delivery-service
			</TooltipContent>
		</Tooltip>
	),
	globals: { viewport: { value: "reflow" } },
	play: async ({ userEvent }) => {
		await userEvent.tab();
		const hint = await screen.findByRole("tooltip");
		await expectWithinViewport(hint);
		await expect(hint.scrollWidth).toBeLessThanOrEqual(hint.clientWidth + 1);
		await expectNoPageOverflow();
	},
});
