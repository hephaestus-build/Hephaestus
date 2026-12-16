import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleTrigger, CollapsibleContent } from "@/components/ui/collapsible";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Collapsible,
	subcomponents: { CollapsibleTrigger, CollapsibleContent },
	tags: ["autodocs"],
	args: { onOpenChange: fn() },
	render: (args) => (
		<Collapsible {...args}>
			<CollapsibleTrigger render={<Button variant="outline" />}>Review details</CollapsibleTrigger>
			<CollapsibleContent>
				Two reviewers requested changes to the workspace invitation flow.
			</CollapsibleContent>
		</Collapsible>
	),
});

/** The trigger follows the disclosure pattern. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await checkPattern(canvas.getByRole("button", { name: "Review details" }), "disclosure");
	},
});

/** Enter reveals the panel and Space closes it without moving focus. */
export const Keyboard = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Review details" });
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await expect(await canvas.findByText(/Two reviewers/u)).toBeVisible();
		await expect(args.onOpenChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "trigger-press" }),
		);
		await userEvent.keyboard(" ");
		await waitFor(async () => expect(trigger).toHaveAttribute("aria-expanded", "false"));
		await expect(trigger).toHaveFocus();
	},
});

/** An initially open panel exposes its content at 320 px. */
export const Expanded = meta.story({
	args: { defaultOpen: true },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Review details" })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await expect(canvas.getByText(/Two reviewers/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A disabled disclosure keeps keyboard focus but ignores Enter. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, args, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Review details" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

/** Keeping a panel mounted does not expose its text while closed. */
export const KeptMounted = meta.story({
	render: (args) => (
		<Collapsible {...args}>
			<CollapsibleTrigger render={<Button />}>Review details</CollapsibleTrigger>
			<CollapsibleContent keepMounted>Two reviewers requested changes.</CollapsibleContent>
		</Collapsible>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Two reviewers/u, { ignore: false })).not.toBeVisible();
	},
});

/** The expanded panel uses the page's dark surface. */
export const DarkMode = meta.story({ ...Expanded.input, globals: { theme: "dark" } });

/** A full SHA-256 digest wraps without pushing the disclosure past the page edge. */
export const LongContent = meta.story({
	args: { defaultOpen: true },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Collapsible {...args}>
			<CollapsibleTrigger render={<Button variant="outline" />}>File checksum</CollapsibleTrigger>
			<CollapsibleContent>
				<code className="wrap-anywhere">
					e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
				</code>
			</CollapsibleContent>
		</Collapsible>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "File checksum" })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await expectNoPageOverflow();
	},
});
