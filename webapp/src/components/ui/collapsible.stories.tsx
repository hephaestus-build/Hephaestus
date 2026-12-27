import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Collapsible,
	CollapsibleTrigger,
	CollapsibleSummary,
	CollapsibleContent,
} from "@/components/ui/collapsible";
import { Input } from "@/components/ui/input";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Collapsible,
	subcomponents: { CollapsibleTrigger, CollapsibleSummary, CollapsibleContent },
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-md">
				<Story />
			</div>
		),
	],
	tags: ["autodocs"],
	args: { onOpenChange: fn() },
	render: (args) => (
		<Collapsible {...args}>
			<CollapsibleSummary>Review details</CollapsibleSummary>
			<CollapsibleContent>
				<p className="text-muted-foreground">
					Two reviewers requested changes to the invitation flow.
				</p>
				<ul className="mt-2 list-disc space-y-1 ps-4 marker:text-muted-foreground">
					<li>Show when the invitation expires.</li>
					<li>Let the owner send a new link.</li>
				</ul>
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
	tags: ["!dev", "!autodocs"],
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
	tags: ["!dev", "!autodocs"],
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
export const DarkMode = meta.story({
	...Expanded.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

/** A full SHA-256 digest wraps without pushing the disclosure past the page edge. */
export const LongContent = meta.story({
	args: { defaultOpen: true },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Collapsible {...args}>
			<CollapsibleSummary>File checksum</CollapsibleSummary>
			<CollapsibleContent>
				<code className="text-xs text-muted-foreground">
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

/** Keep an unfinished edit across a round trip through the disclosure. */
export const Draft = meta.story({
	render: (args) => (
		<Collapsible {...args}>
			<CollapsibleSummary>Edit note</CollapsibleSummary>
			<CollapsibleContent keepMounted>
				<div className="py-1">
					<Input aria-label="Note" placeholder="Add a note for the next review" />
				</div>
			</CollapsibleContent>
		</Collapsible>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Edit note" });
		await userEvent.click(trigger);
		const note = canvas.getByRole("textbox", { name: "Note" });
		await userEvent.type(note, "Check the fallback");
		// WebKit clips the ring at the panel edge even with overflow-clip-margin.
		await expect(note.closest("[data-slot=collapsible-panel]")).toHaveStyle({
			overflow: "visible",
		});
		await userEvent.tab({ shift: true });
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(canvas.queryByRole("textbox")).toBeNull());
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("textbox", { name: "Note" })).toHaveValue("Check the fallback");
	},
});
