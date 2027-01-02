import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { renderDialog } from "@/stories/DialogExample";
import { expectSettledVisible } from "@/stories/overlay";

import { EntryLinksDialog } from "./EntryLinksDialog";
import { entryByKey, managedEntries } from "./manage-examples";

const meta = preview.meta({
	component: EntryLinksDialog,
	render: renderDialog(EntryLinksDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		entry: entryByKey("keep-functions-small"),
		side: "helpsWith",
		entries: managedEntries,
		open: true,
		pending: false,
		onOpenChange: fn(),
		onSubmit: fn(async () => true),
	},
	argTypes: { entry: { control: false }, entries: { control: false } },
});

/**
 * A practice can help with competencies, learning outcomes and activities. What it helps with is
 * checked, and an entry that members do not see says so.
 */
export const Default = meta.story({
	play: async () => {
		await expectSettledVisible(
			await screen.findByRole("heading", {
				name: "What “Keep functions small and single-purpose” helps with",
			}),
		);
		const competencies = within(screen.getByRole("group", { name: "Competencies" }));
		await expect(
			competencies.getByRole("checkbox", { name: "Limiting work to one thing" }),
		).toBeChecked();
		await expect(
			competencies.getByRole("checkbox", { name: "Testing your changes" }),
		).not.toBeChecked();
		await expect(competencies.getByText("Archived")).toBeVisible();
		await expect(screen.getByRole("group", { name: "Learning outcomes" })).toBeVisible();
		await expect(screen.getByRole("group", { name: "Activities" })).toBeVisible();
		await expect(screen.queryByRole("group", { name: "Practices" })).toBeNull();
	},
});

/** The other direction: everything that can help with a learning outcome. A new choice goes to the end. */
export const WhatHelps = meta.story({
	args: { entry: entryByKey("make-parts-that-work-alone"), side: "helpedBy" },
	play: async ({ args }) => {
		await expectSettledVisible(
			await screen.findByRole("heading", { name: /^What helps with “Split a large change/u }),
		);
		await expect(screen.queryByRole("group", { name: "Competencies" })).toBeNull();
		await userEvent.click(screen.getByRole("checkbox", { name: "Ask early when you are stuck" }));
		await userEvent.click(screen.getByRole("button", { name: "Save" }));
		const from = entryByKey("make-parts-that-work-alone").helpedBy.map(({ key }) => key);
		await expect(args.onSubmit).toHaveBeenCalledWith(
			expect.objectContaining({ key: "make-parts-that-work-alone" }),
			{ from, to: [...from, "ask-early"] },
		);
	},
});

/** With nothing chosen, members find the entry only in its list. The server gets what the admin saw and the new choice. */
export const ChooseNone = meta.story({
	play: async ({ args }) => {
		await userEvent.click(
			await screen.findByRole("checkbox", { name: "Limiting work to one thing" }),
		);
		await userEvent.click(screen.getByRole("checkbox", { name: "Writing maintainable code" }));
		await userEvent.click(screen.getByRole("button", { name: "Save" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(
			expect.objectContaining({ key: "keep-functions-small" }),
			{ from: ["limiting-work-to-one-thing", "writing-maintainable-code"], to: [] },
		);
		await waitFor(async () => expect(args.onOpenChange).toHaveBeenCalledWith(false));
	},
});

/** A search narrows the choice. What was chosen before stays chosen while it is out of view. */
export const Search = meta.story({
	args: { entry: entryByKey("make-parts-that-work-alone"), side: "helpedBy" },
	play: async ({ args }) => {
		const search = await screen.findByRole("searchbox", { name: "Search by name" });
		await userEvent.type(search, "nothing like this");
		await expect(screen.getByText("Nothing has this in its name.")).toBeVisible();
		await userEvent.clear(search);
		await userEvent.type(search, "early");
		await expect(screen.getAllByRole("checkbox")).toHaveLength(1);
		await userEvent.click(screen.getByRole("checkbox", { name: "Ask early when you are stuck" }));
		await userEvent.click(screen.getByRole("button", { name: "Save" }));
		const entry = entryByKey("make-parts-that-work-alone");
		const from = entry.helpedBy.map(({ key }) => key);
		await expect(args.onSubmit).toHaveBeenCalledWith(entry, { from, to: [...from, "ask-early"] });
	},
});

/** Nothing in the workspace can help yet. */
export const NothingToChoose = meta.story({
	args: { entries: [] },
	play: async () => {
		await expectSettledVisible(await screen.findByText("There is nothing to choose yet."));
	},
});

/** Nothing changed, so Save closes the dialog and sends nothing. */
export const SaveWithoutAChange = meta.story({
	play: async ({ args }) => {
		await userEvent.click(await screen.findByRole("button", { name: "Save" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
		await expect(args.onSubmit).not.toHaveBeenCalled();
	},
});

/** The server refused the change, and the host said why. The dialog stays open with the choice. */
export const SaveRefused = meta.story({
	args: { onSubmit: fn(async () => false) },
	play: async ({ args }) => {
		const added = await screen.findByRole("checkbox", { name: "Testing your changes" });
		await userEvent.click(added);
		await userEvent.click(screen.getByRole("button", { name: "Save" }));
		await waitFor(async () => expect(args.onSubmit).toHaveBeenCalledTimes(1));
		await expect(args.onOpenChange).not.toHaveBeenCalled();
		await expect(added).toBeChecked();
	},
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ args }) => {
		await expect(await screen.findByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		const box = screen.getByRole("checkbox", { name: "Limiting work to one thing" });
		await expect(box).toBeDisabled();
		// A refusal needs the choice, so the dialog stays until the answer.
		await expect(screen.queryByRole("button", { name: "Close" })).toBeNull();
		await userEvent.keyboard("{Escape}");
		await expect(box).toBeVisible();
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

/** Somebody deleted the entry while the dialog was open. It says so, and it offers only to close. */
export const EntryIsGone = meta.story({
	args: { entry: null },
	play: async ({ args }) => {
		await expectSettledVisible(
			await screen.findByRole("heading", { name: "This is no longer here" }),
		);
		await expect(screen.queryByRole("button", { name: "Save" })).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: "Close" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** Long names wrap in the title and beside each box. */
export const LongNames = meta.story({
	args: {
		entry: { ...entryByKey("keep-functions-small"), name: longName },
		entries: managedEntries.map((entry) => ({ ...entry, name: `${entry.name}: ${longName}` })),
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectSettledVisible(
			await screen.findByRole("heading", { name: `What “${longName}” helps with` }),
		);
	},
});
