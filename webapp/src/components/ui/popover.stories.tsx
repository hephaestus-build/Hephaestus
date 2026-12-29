import { checkPattern } from "@ui-sdk/core/testing";
import type { ComponentProps } from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Popover,
	PopoverTrigger,
	PopoverContent,
	PopoverHeader,
	PopoverTitle,
	PopoverDescription,
	PopoverClose,
} from "@/components/ui/popover";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";

function LinkAccess({
	motion,
	...props
}: ComponentProps<typeof Popover> & Pick<ComponentProps<typeof PopoverContent>, "motion">) {
	return (
		<Popover {...props}>
			<PopoverTrigger render={<Button variant="outline" />}>Who has access?</PopoverTrigger>
			<PopoverContent motion={motion}>
				<PopoverHeader>
					<PopoverTitle>Link access</PopoverTitle>
					<PopoverDescription>Only workspace members can open this link.</PopoverDescription>
				</PopoverHeader>
				<div className="flex justify-end">
					<PopoverClose render={<Button size="sm" variant="secondary" />}>Got it</PopoverClose>
				</div>
			</PopoverContent>
		</Popover>
	);
}

const meta = preview.type<{ args: { triggerDisabled?: boolean } }>().meta({
	component: Popover,
	subcomponents: {
		PopoverTrigger,
		PopoverContent,
		PopoverHeader,
		PopoverTitle,
		PopoverDescription,
		PopoverClose,
	},
	argTypes: { presentation: { control: "inline-radio", options: ["popover", "sheet", "auto"] } },
	parameters: { controls: { include: ["presentation"] }, layout: "centered" },
	args: { presentation: "popover", onOpenChange: fn() },
	render: (args) => <LinkAccess {...args} />,
});

/** The popover has a name, a description and a focusable close action. */
export const Default = meta.story({
	parameters: { controls: { include: ["presentation", "openOnHover"] } },
	args: { openOnHover: false },
	argTypes: { openOnHover: { control: "boolean" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Who has access?" }));
		const dialog = await screen.findByRole("dialog", { name: "Link access" });
		await expectSettledVisible(dialog);
		await expect(dialog).not.toHaveAttribute("data-instant");
		await expect(dialog).toHaveAccessibleDescription("Only workspace members can open this link.");
		await expect(canvas.getByRole("button", { name: "Who has access?" })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await waitFor(async () => expect(dialog.contains(document.activeElement)).toBe(true));
		await expect(screen.getByRole("button", { name: "Got it" })).toHaveFocus();
	},
});

/** Escape reports the dismissal and restores focus to the trigger. */
export const Keyboard = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("button", { name: "Who has access?" });
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await expectSettledVisible(await screen.findByRole("dialog", { name: "Link access" }));
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "escape-key" }),
		);
	},
});

/** An explanation that opens on hover fades into view without scaling. */
export const Fade = meta.story({
	args: { openOnHover: true, delay: 0 },
	render: (args) => <LinkAccess {...args} motion="fade" />,
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.hover(canvas.getByRole("button", { name: "Who has access?" }));
		await expectSettledVisible(await screen.findByRole("dialog", { name: "Link access" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "trigger-hover" }),
		);
	},
});

/** A modal popover keeps focus inside until its close action dismisses it. */
export const Modal = meta.story({
	args: { modal: true },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Who has access?" }));
		const dialog = await screen.findByRole("dialog", { name: "Link access" });
		await waitFor(async () => expect(dialog.contains(document.activeElement)).toBe(true));
		await checkPattern(dialog, "dialog");
		await userEvent.click(await screen.findByRole("button", { name: "Got it" }));
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "close-press" }),
		);
	},
});

/** The same content fits as a sheet at 320 px. */
export const Sheet = meta.story({
	args: { presentation: "sheet" },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Who has access?" }));
		const sheet = await screen.findByRole("dialog", { name: "Link access" });
		// The sheet keeps its drag animation paused at the open position. Check its box instead.
		await waitFor(async () => {
			await expect(sheet).toHaveAttribute("data-open");
			await expect(sheet.closest("[data-starting-style]")).toBeNull();
			await expect(sheet).toBeVisible();
			const { left, right, top, bottom } = sheet.getBoundingClientRect();
			await expect(left).toBeCloseTo(0);
			await expect(right).toBeCloseTo(window.innerWidth);
			await expect(top).toBeGreaterThanOrEqual(-1);
			await expect(bottom).toBeLessThanOrEqual(window.innerHeight + 1);
		});
		await expectNoPageOverflow();
	},
});

/** The popup surface remains distinct from the dark page. */
export const DarkMode = meta.story({
	...Fade.input,
	globals: { theme: "dark" },
});

/** The unavailable trigger announces its state and ignores the keyboard. */
export const Disabled = meta.story({
	args: { triggerDisabled: true },
	argTypes: {
		triggerDisabled: {
			description: "Keep the trigger focusable while disabled.",
			control: "boolean",
		},
	},
	parameters: { controls: { include: ["triggerDisabled", "presentation"] } },
	render: ({ triggerDisabled, ...args }) => (
		<Popover {...args}>
			<PopoverTrigger
				disabled={triggerDisabled}
				focusableWhenDisabled
				render={<Button variant="outline" />}
			>
				Who has access?
			</PopoverTrigger>
			<PopoverContent>
				<PopoverTitle>Link access</PopoverTitle>
			</PopoverContent>
		</Popover>
	),
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("button", { name: "Who has access?" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await expect(trigger).toHaveAttribute("aria-disabled", "true");
		await userEvent.keyboard("{Enter}");
		await expect(screen.queryByRole("dialog")).toBeNull();
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

/** A long identifier wraps even if the preferred width exceeds the available space. */
export const LongRepository = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Popover {...args}>
			<PopoverTrigger render={<Button variant="outline" />}>Repository</PopoverTrigger>
			<PopoverContent className="w-96">
				<PopoverTitle>Repository name</PopoverTitle>
				<PopoverDescription>
					workspace-invitation-and-membership-notification-delivery-service
				</PopoverDescription>
				<PopoverClose render={<Button />}>Close</PopoverClose>
			</PopoverContent>
		</Popover>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Repository" }));
		const panel = await screen.findByRole("dialog", { name: "Repository name" });
		await expectSettledVisible(panel);
		await expectWithinViewport(panel);
		await expect(panel.scrollWidth).toBeLessThanOrEqual(panel.clientWidth + 1);
	},
});
