import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { LearningCatalogEntry } from "@/api/types.gen";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { Button } from "@/components/ui/button";
import type { EntryKindText } from "@/modules/learning/entry/entry-text";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { nextFrame } from "@/test/async";

import { newCatalogEntry, type ShownCatalogEntry } from "./catalog-entry";
import { catalogEntryByKey, catalogListItems } from "./catalog-examples";
import { CatalogEntryPage, type CatalogEntryPageProps } from "./CatalogEntryPage";

const competency = catalogEntryByKey("limiting-work");
const waiting = catalogEntryByKey("one-logical-change");
const guide = catalogEntryByKey("stacked-changes");

const added = newCatalogEntry("review-within-a-day", "PRACTICE", "Review within a day");

const practiceKind: EntryKindText = { page: () => "NEEDED" };
const outcomeKind: EntryKindText = { page: () => "OPTIONAL" };

const ready = (entry: ShownCatalogEntry): CatalogEntryPageProps["state"] => ({
	status: "ready",
	entry,
	items: catalogListItems,
	itemsCurrent: true,
});

const meta = preview.meta({
	component: CatalogEntryPage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		back: (
			<PageBackLink render={<a href="?page=learning-catalog" />}>
				Back to Learning catalog
			</PageBackLink>
		),
		state: ready(competency),
		kindText: outcomeKind,
		look: ({ name, onChange }) => (
			<Button variant="outline" size="sm" onClick={() => onChange({ color: "green" })}>
				{`Change icon and color for ${name}`}
			</Button>
		),
		entryLink: ({ key }) => <a href={`?entry=${key}`} />,
		pending: null,
		conflict: null,
		refusal: null,
		onSave: fn(async () => true),
		onSaveOver: fn(async () => true),
		onLoadLatest: fn(async () => true),
		onKeep: fn(),
		onReset: fn(),
		onSetOffered: fn(),
	},
});

const summaryField = () => screen.getByRole("textbox", { name: "Summary" });

async function openMenu(name: string) {
	await userEvent.click(screen.getByRole("button", { name: `More actions for ${name}` }));
	return within(await screen.findByRole("menu"));
}

const savedWith = (entry: LearningCatalogEntry, summary: string) => ({
	...entry.content,
	text: { ...entry.content.text, summary },
});

/** A competency as Hephaestus brings it. Nothing changed, so there is nothing to save. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Limiting work to one thing" }),
		).toBeVisible();
		await expect(
			canvas.getByText("Workspaces can take this text, and a new workspace starts with it."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		const helps = within(canvas.getByRole("list", { name: "What helps" }));
		await expect(helps.getAllByRole("listitem")).toHaveLength(2);
	},
});

/** One Save sends the text, the look and the links, with the tag that the admin read. */
export const SaveEverything = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.clear(summaryField());
		await userEvent.type(summaryField(), "One at a time.");
		await userEvent.click(canvas.getByRole("button", { name: /^Change icon and color/u }));
		await userEvent.click(
			canvas.getByRole("button", { name: "Move Make parts that work alone down" }),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(args.onSave).toHaveBeenCalledWith(
			{
				...savedWith(competency, "One at a time."),
				color: "green",
				helpedBy: ["one-logical-change", "make-parts-that-work-alone"],
			},
			competency.tag,
		);
	},
});

export const ChooseWhatHelps = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Choose what helps" }));
		// A competency cannot help with another one.
		await expect(canvas.queryByRole("checkbox", { name: "Working together" })).toBeNull();
		await userEvent.click(await canvas.findByRole("checkbox", { name: "How to stack changes" }));
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(args.onSave).toHaveBeenCalledWith(
			{
				...competency.content,
				helpedBy: [...competency.content.helpedBy, "stacked-changes"],
			},
			competency.tag,
		);
	},
});

/** A release can take away what a text still names. The next save leaves it out, and the page says so. */
export const HelperIsGone = meta.story({
	args: {
		state: ready({
			...competency,
			content: { ...competency.content, helpedBy: ["an-old-practice", "one-logical-change"] },
		}),
	},
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByText("an-old-practice is no longer in the catalog. The next save leaves it out."),
		).toBeVisible();
		await userEvent.type(summaryField(), " Also yours.");
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(args.onSave).toHaveBeenCalledWith(
			expect.objectContaining({ helpedBy: ["one-logical-change"] }),
			competency.tag,
		);
	},
});

/** The list is older than the text, so a name that it does not have can be new. The page waits for it. */
export const ReadingTheList = meta.story({
	args: {
		state: {
			status: "ready",
			entry: {
				...competency,
				content: { ...competency.content, helpedBy: ["a-new-practice", "one-logical-change"] },
			},
			items: catalogListItems,
			itemsCurrent: false,
		},
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.queryByText(/no longer in the catalog/u)).toBeNull();
		await userEvent.type(canvas.getByRole("textbox", { name: "Name" }), " again{Enter}");
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

/** An entry that the catalog does not have yet. It has no menu, and the first save sends no tag. */
export const NewEntry = meta.story({
	args: {
		state: ready(added),
		kindText: practiceKind,
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("New practice of the catalog.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^More actions/u })).toBeNull();

		const add = canvas.getByRole("button", { name: "Add to the catalog" });
		await userEvent.click(add);
		await expect(args.onSave).not.toHaveBeenCalled();
		await waitFor(async () => expect(summaryField()).toHaveFocus());

		await userEvent.type(summaryField(), "Nobody waits.");
		await userEvent.type(canvas.getByRole("textbox", { name: "Page" }), "Look each morning.");
		await userEvent.click(add);
		await expect(args.onSave).toHaveBeenCalledWith(
			{
				...added.content,
				text: { ...added.content.text, summary: "Nobody waits.", page: "Look each morning." },
			},
			null,
		);
	},
});

/** Hephaestus has a new text. To take it ends the text that was written here, so the page asks. */
export const TakeTheNewText = meta.story({
	args: { state: ready(waiting), kindText: practiceKind },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Take the new text" }));
		await expect(args.onReset).not.toHaveBeenCalled();
		const question = within(await screen.findByRole("alertdialog"));
		await expect(question.getByText(/you cannot undo this/u)).toBeVisible();
		await userEvent.click(question.getByRole("button", { name: "Take the new text" }));
		await expect(args.onReset).toHaveBeenCalledWith(
			expect.objectContaining({
				name: waiting.content.text.name,
				tag: waiting.tag,
				released: true,
			}),
		);
	},
});

export const KeepOurs = meta.story({
	args: { state: ready(waiting), kindText: practiceKind },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Keep ours" }));
		await expect(args.onKeep).toHaveBeenCalledWith(waiting.tag);
	},
});

/** Hephaestus has no text for it, so without the one that was written here the entry is gone. */
export const DeleteAnEntry = meta.story({
	args: { state: ready(guide), kindText: practiceKind },
	play: async ({ args }) => {
		const menu = await openMenu("How to stack changes");
		await userEvent.click(menu.getByRole("menuitem", { name: "Delete guide" }));
		const question = within(await screen.findByRole("alertdialog"));
		await userEvent.click(question.getByRole("button", { name: "Delete guide" }));
		await expect(args.onReset).toHaveBeenCalledWith(
			expect.objectContaining({ tag: guide.tag, released: false }),
		);
	},
});

export const Excluded = meta.story({
	args: { state: ready({ ...competency, offered: false }) },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Excluded")).toBeVisible();
		await expect(
			canvas.getByText("No workspace can take it. A workspace that has it keeps it."),
		).toBeVisible();
		const menu = await openMenu("Limiting work to one thing");
		await userEvent.click(menu.getByRole("menuitem", { name: "Include for workspaces" }));
		await expect(args.onSetOffered).toHaveBeenCalledWith(
			{ name: "Limiting work to one thing", tag: competency.tag },
			true,
		);
	},
});

/** Another admin saved first. The text of this admin stays until they choose. */
export const ChangedByAnotherAdmin = meta.story({
	args: { conflict: "CHANGED" },
	play: async ({ args, canvas }) => {
		await userEvent.type(summaryField(), " Mine.");
		await expect(canvas.getByText("Another admin changed this competency")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Save" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Save mine" }));
		await expect(args.onSaveOver).toHaveBeenCalledWith(
			savedWith(competency, `${competency.content.text.summary} Mine.`),
		);
	},
});

/** To load theirs drops what this admin wrote. */
export const LoadTheirs = meta.story({
	args: { conflict: "CHANGED" },
	play: async ({ args, canvas }) => {
		await userEvent.type(summaryField(), " Mine.");
		await userEvent.click(canvas.getByRole("button", { name: "Load theirs" }));
		await expect(args.onLoadLatest).toHaveBeenCalledOnce();
		await waitFor(async () => expect(summaryField()).toHaveValue(competency.content.text.summary));
		// The button that had the focus is gone: the title of the page takes it.
		await waitFor(async () => expect(canvas.getByRole("heading", { level: 1 })).toHaveFocus());
	},
});

export const DeletedByAnotherAdmin = meta.story({
	args: { conflict: "GONE" },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("This competency is no longer in the catalog")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Load theirs" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /^More actions/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Add it again" }));
		await expect(args.onSaveOver).toHaveBeenCalledWith(competency.content);
	},
});

/** The reason is the server's own sentence. */
export const Refused = meta.story({
	args: { refusal: "The page holds HTML. Remove it.", onSave: fn(async () => false) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This text is not saved")).toBeVisible();
		await userEvent.type(summaryField(), " Mine.");
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(summaryField()).toHaveValue(`${competency.content.text.summary} Mine.`);
	},
});

export const Saving = meta.story({
	args: { pending: "SAVE" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Save" })).toHaveAttribute("aria-busy", "true");
		await expect(summaryField()).toBeDisabled();
	},
});

/** The server takes the text. The fields are disabled while the save runs, and the focus comes back. */
function SavingHost(args: CatalogEntryPageProps) {
	const [saving, setSaving] = useState(false);
	const [entry, setEntry] = useState<ShownCatalogEntry>(competency);
	return (
		<CatalogEntryPage
			{...args}
			state={ready(entry)}
			pending={saving ? "SAVE" : null}
			onSave={async (content, tag) => {
				setSaving(true);
				await nextFrame();
				await nextFrame();
				await args.onSave(content, tag);
				setEntry({ ...entry, content });
				setSaving(false);
				return true;
			}}
		/>
	);
}

export const SaveKeepsTheFocus = meta.story({
	render: (args) => <SavingHost {...args} />,
	play: async ({ args, canvas }) => {
		const name = canvas.getByRole("textbox", { name: "Name" });
		await userEvent.type(name, " again{Enter}");
		await waitFor(async () => expect(name).toBeDisabled());
		await waitFor(async () => expect(name).toHaveFocus());

		await userEvent.type(summaryField(), " More.");
		const save = canvas.getByRole("button", { name: "Save" });
		await userEvent.click(save);
		await waitFor(async () => expect(args.onSave).toHaveBeenCalledTimes(2));
		await waitFor(async () => expect(save).toHaveAttribute("aria-disabled", "true"));
		await expect(save).toHaveFocus();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading the text" })).toBeVisible();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: {
			status: "error",
			error: new Error("The server did not answer"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load this text")).toBeVisible();
	},
});

/** A later read failed. What the admin writes stays. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			entry: competency,
			items: catalogListItems,
			itemsCurrent: true,
			refreshFailure: {
				error: new Error("The server did not answer"),
				pending: false,
				onRetry: fn(),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh this text")).toBeVisible();
		await expect(summaryField()).toBeEnabled();
	},
});

export const Narrow = meta.story({
	args: { state: ready(waiting), kindText: practiceKind },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
