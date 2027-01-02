import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ManagedLearningEntry } from "@/api/types.gen";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { deferred } from "@/test/async";

import type { EntryConflict } from "./entry-conflict";
import type { EditableText, EntryKindText } from "./entry-text";
import { type EntryTextWrite, EntryManagePage, type EntryManagePageProps } from "./EntryManagePage";
import {
	competencyText,
	entryByKey,
	entryVersions,
	managedEntries,
	otherAdmin,
	practiceText,
} from "./manage-examples";

/** An ACTIVE practice that the workspace changed, with a draft that Ada Lovelace saved. */
const withDraft = entryByKey("keep-each-commit-to-one-logical-change");
const published = entryByKey("keep-the-change-reviewable");
/** What a practice adds to the name and the summary: nothing but a page that it needs. */
const practiceKind: EntryKindText = { page: () => "NEEDED" };

const meta = preview.meta({
	component: EntryManagePage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		back: <PageBackLink render={<a href="?page=learning" />}>Back to Learning</PageBackLink>,
		state: { status: "ready", entry: withDraft, content: practiceText },
		versions: { status: "ready", versions: entryVersions },
		readingVersion: null,
		entries: managedEntries,
		kindText: practiceKind,
		entryLink: ({ key }) => <a href={`?entry=${key}`} />,
		pending: null,
		pendingVersion: null,
		conflict: null,
		refusal: null,
		releaseLink: <a href="?page=release" />,
		onSaveDraft: fn(async () => true),
		onPublish: fn(async () => "PUBLISHED" as const),
		onDiscardDraft: fn(async () => true),
		onSaveOver: fn(async () => true),
		onLoadLatest: fn(async () => true),
		onSetLinks: fn(async () => true),
		onSetState: fn(),
		onDelete: fn(),
		onUseVersion: fn(),
		onReadVersion: fn(),
		onCloseVersion: fn(),
	},
});

async function openMenu(name: string) {
	await userEvent.click(screen.getByRole("button", { name: `More actions for ${name}` }));
	return within(await screen.findByRole("menu"));
}

/**
 * A practice with a draft. The note under the text says who saved the draft and what members see.
 * The draft has no change yet, so only Publish and Discard draft are ready.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: withDraft.name })).toBeVisible();
		await expect(
			canvas.getByText("Practice that helps with Limiting work to one thing."),
		).toBeVisible();
		await expect(canvas.getByText("Changed here")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Publish" }).closest("form")).toHaveTextContent(
			/Draft saved .* by Ada Lovelace\. Members see the published text until you publish this one\./u,
		);
		await expect(canvas.getByRole("button", { name: "Publish" })).not.toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Save draft" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Discard draft" })).toBeEnabled();
		await expect(
			within(canvas.getByRole("region", { name: "Versions" })).getAllByRole("listitem"),
		).toHaveLength(3);
	},
});

/** Without a draft and without a change there is nothing to save, publish or discard. */
export const PublishedText = meta.story({
	args: {
		state: { status: "ready", entry: published, content: practiceText },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Members see this text.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Publish" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Save draft" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.queryByRole("button", { name: "Discard draft" })).toBeNull();
	},
});

/** The first change says that it is not saved. Save draft sends the whole text. */
export const SaveADraft = meta.story({
	args: {
		state: { status: "ready", entry: published, content: practiceText },
	},
	play: async ({ args, canvas }) => {
		const summary = canvas.getByRole("textbox", { name: "Summary" });
		await userEvent.clear(summary);
		await userEvent.type(summary, "One commit, one change.");
		await expect(canvas.getByText("You have changes that are not saved.")).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(args.onSaveDraft).toHaveBeenCalledWith({
			content: { ...practiceText, summary: "One commit, one change." },
			expectedRevision: null,
			currentVersion: published.currentVersion,
		});
		await expect(args.onPublish).not.toHaveBeenCalled();
	},
});

/** Publish takes the text as it stands on the screen, also with changes that no draft holds yet. */
export const PublishWithChanges = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Name" }), " at a time");
		await userEvent.click(canvas.getByRole("button", { name: "Publish" }));
		await expect(args.onPublish).toHaveBeenCalledWith({
			content: { ...practiceText, name: `${practiceText.name} at a time` },
			expectedRevision: withDraft.draft?.revision,
			currentVersion: null,
			changes: true,
		});
	},
});

/** A text back at what the server holds is no change: nothing asks to be saved. */
export const ChangeTakenBack = meta.story({
	args: {
		state: { status: "ready", entry: published, content: practiceText },
	},
	play: async ({ canvas }) => {
		const name = canvas.getByRole("textbox", { name: "Name" });
		await userEvent.type(name, "!");
		await expect(canvas.getByRole("button", { name: "Save draft" })).not.toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.type(name, "{Backspace}");
		await expect(canvas.getByRole("button", { name: "Save draft" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByText("Members see this text.")).toBeVisible();
	},
});

/**
 * A draft holds unfinished work: without a summary and a page it is saved. The bar says what the
 * text still needs, and Publish refuses it with a link to each field.
 */
export const UnfinishedDraft = meta.story({
	render: (args) => <DraftHost {...args} firstSave={({ content }) => ({ saved: content })} />,
	play: async ({ args, canvas }) => {
		const summary = canvas.getByRole("textbox", { name: "Summary" });
		await userEvent.clear(summary);
		await userEvent.clear(canvas.getByRole("textbox", { name: "Page" }));
		await expect(
			canvas.getByText(
				"To publish, it still needs a summary, a page, a place in the page for split-order.svg and a place in the page for visual.svg.",
			),
		).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(args.onSaveDraft).toHaveBeenCalledWith({
			content: { ...practiceText, summary: "", page: null },
			expectedRevision: withDraft.draft?.revision,
			currentVersion: null,
		});

		await userEvent.click(canvas.getByRole("button", { name: "Publish" }));
		await expect(canvas.getByRole("heading", { name: "There are 4 problems" })).toBeVisible();
		await expect(summary).toHaveAccessibleDescription(expect.stringContaining("Enter a summary."));
		await expect(summary).toHaveFocus();
		await expect(
			canvas.getByRole("link", { name: "Write the page. Members open it to read it." }),
		).toBeVisible();
		await expect(args.onPublish).not.toHaveBeenCalled();
	},
});

/** The one thing that a draft needs is its name. */
export const DraftWithoutAName = meta.story({
	play: async ({ args, canvas }) => {
		const name = canvas.getByRole("textbox", { name: "Name" });
		await userEvent.clear(name);
		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));

		await expect(canvas.getByRole("heading", { name: "There is a problem" })).toBeVisible();
		await expect(name).toHaveAccessibleDescription("Enter a name.");
		await expect(name).toHaveFocus();
		await expect(args.onSaveDraft).not.toHaveBeenCalled();
	},
});

/** A picture line that still says "Describe the picture" is not published. */
export const PictureWithoutDescription = meta.story({
	args: {
		state: {
			status: "ready",
			entry: withDraft,
			content: {
				...practiceText,
				page: "![Describe the picture](split-order.svg)",
				pictures: practiceText.pictures.slice(0, 1),
			},
		},
	},
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByText("To publish, it still needs a description of split-order.svg."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Publish" }));
		await expect(
			canvas.getByRole("link", {
				name: "Replace “Describe the picture” with what split-order.svg shows.",
			}),
		).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: "Page" })).toHaveFocus();
		await expect(args.onPublish).not.toHaveBeenCalled();
	},
});

/**
 * The server refuses what the page does not check, such as HTML in the page. Its sentence stands
 * beside the buttons, and the text stays.
 */
export const RefusedByTheServer = meta.story({
	args: {
		refusal: {
			write: "PUBLISH",
			reason: "The page has HTML in line 12. Write it in Markdown.",
		},
	},
	play: async ({ canvas }) => {
		const alert = canvas.getByText("This text is not published").closest("[data-slot=alert]");
		await expect(alert).toHaveTextContent("The page has HTML in line 12. Write it in Markdown.");
		await expect(canvas.getByRole("textbox", { name: "Name" })).toHaveValue(practiceText.name);
		await expect(canvas.getByRole("button", { name: "Publish" })).not.toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/**
 * The server refused the text that the admin saved over another admin's draft. The reason stands
 * with the two ways out, and the text stays for the correction.
 */
export const RefusedAfterAConflict = meta.story({
	args: {
		conflict: { reason: "CHANGED", updatedBy: otherAdmin, updatedAt: minutesBefore(5) },
		refusal: { write: "SAVE", reason: "The page has HTML in line 12. Write it in Markdown." },
	},
	play: async ({ canvas }) => {
		const alert = canvas.getByText("This draft is not saved").closest("[data-slot=alert]");
		await expect(alert).toHaveTextContent("The page has HTML in line 12. Write it in Markdown.");
		await userEvent.type(canvas.getByRole("textbox", { name: "Summary" }), " More.");
		await expect(canvas.getByRole("button", { name: "Save mine" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Load theirs" })).toBeEnabled();
		await expect(canvas.getByRole("textbox", { name: "Page" })).toBeEnabled();
	},
});

/**
 * Another admin saved the draft before this admin published it. This admin wrote nothing, so there is
 * no text to keep: the page offers only the new one.
 */
export const PublishRefusedWithoutChanges = meta.story({
	args: { conflict: { reason: "CHANGED", updatedBy: otherAdmin, updatedAt: minutesBefore(5) } },
	play: async ({ args, canvas }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("It is not published.");
		await expect(alert).not.toHaveTextContent("Your text");
		await expect(canvas.queryByRole("button", { name: "Save mine" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Load theirs" }));
		await expect(args.onLoadLatest).toHaveBeenCalledOnce();
	},
});

const onRefresh = fn();

/** A later read failed. The page keeps the last text that it read, and says that it can be old. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			entry: withDraft,
			content: practiceText,
			refreshFailure: { error: { status: 500 }, pending: false, onRetry: onRefresh },
		},
	},
	play: async ({ canvas }) => {
		const alert = canvas.getByText("We could not refresh this text").closest("[data-slot=alert]");
		await expect(alert).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: "Name" })).toHaveValue(practiceText.name);

		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRefresh).toHaveBeenCalledOnce();
	},
});

const theirs: EditableText = { ...practiceText, summary: "Grace wrote this summary." };

type SaveAnswer =
	| { saved: EditableText }
	| { conflict: EntryConflict["reason"] }
	| { failed: true };

/**
 * A host as the route will be: it keeps what the server holds and answers each write. `firstSave`
 * is the answer to the first Save draft. Every later save is taken.
 */
function DraftHost({
	firstSave,
	entry = withDraft,
	...props
}: EntryManagePageProps & {
	firstSave: (write: EntryTextWrite) => SaveAnswer | Promise<SaveAnswer>;
	entry?: ManagedLearningEntry;
}) {
	const [server, setServer] = useState({
		entry,
		content: practiceText,
	});
	const [conflict, setConflict] = useState<EntryConflict | null>(null);
	const [pending, setPending] = useState<EntryManagePageProps["pending"]>(null);
	const [saves, setSaves] = useState(0);
	const take = (content: EditableText) => {
		setServer((held) => ({
			entry: {
				...held.entry,
				draft: {
					revision: (held.entry.draft?.revision ?? 0) + 1,
					updatedAt: minutesBefore(0),
					updatedBy: held.entry.draft?.updatedBy ?? null,
				},
			},
			content,
		}));
		setConflict(null);
		return true;
	};
	return (
		<EntryManagePage
			{...props}
			state={{ status: "ready", ...server }}
			conflict={conflict}
			pending={pending}
			onSaveDraft={async (write) => {
				void props.onSaveDraft(write);
				setSaves(saves + 1);
				setPending("SAVE");
				const answer = saves === 0 ? await firstSave(write) : { saved: write.content };
				setPending(null);
				if ("saved" in answer) {
					return take(answer.saved);
				}
				if ("conflict" in answer) {
					setConflict(
						answer.conflict === "OTHER_VERSION"
							? { reason: answer.conflict }
							: {
									reason: answer.conflict,
									updatedBy: answer.conflict === "CHANGED" ? otherAdmin : null,
									updatedAt: answer.conflict === "CHANGED" ? minutesBefore(5) : null,
								},
					);
				}
				return false;
			}}
			onSaveOver={async (content) => {
				void props.onSaveOver(content);
				return take(content);
			}}
			onLoadLatest={async () => {
				void props.onLoadLatest();
				if (conflict !== null && conflict.reason !== "CHANGED") {
					// The other admin published a text, so the server holds no draft now.
					setServer((held) => ({
						entry: { ...held.entry, draft: null },
						content: theirs,
					}));
					setConflict(null);
					return true;
				}
				return take(theirs);
			}}
		/>
	);
}

async function saveAChange(canvas: { getByRole: typeof screen.getByRole }) {
	const summary = canvas.getByRole("textbox", { name: "Summary" });
	await userEvent.clear(summary);
	await userEvent.type(summary, "My summary.");
	await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
	return summary;
}

/**
 * Another admin saved the draft first. The page keeps the text of this admin and asks which one
 * stays. "Load theirs" says before the press that it loses what this admin wrote.
 */
export const SecondAdminSavedFirst = meta.story({
	render: (args) => <DraftHost {...args} firstSave={() => ({ conflict: "CHANGED" })} />,
	play: async ({ args, canvas }) => {
		const summary = await saveAChange(canvas);
		await expect(args.onSaveDraft).toHaveBeenCalledWith({
			content: { ...practiceText, summary: "My summary." },
			expectedRevision: withDraft.draft?.revision,
			currentVersion: null,
		});

		const title = await canvas.findByText(/Grace Hopper saved this draft/u);
		const alert = title.closest("[data-slot=alert]");
		await expect(alert).toHaveTextContent(/5 minutes ago/u);
		await expect(alert).toHaveTextContent("Your text is still here, and it is not saved.");
		await expect(summary).toHaveValue("My summary.");
		await expect(canvas.queryByRole("button", { name: "Save draft" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Publish" })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Load theirs" }));
		await expect(args.onLoadLatest).toHaveBeenCalledOnce();
		await waitFor(async () => {
			await expect(summary).toHaveValue("Grace wrote this summary.");
		});
		await expect(canvas.getByRole("button", { name: "Save draft" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		// The button that had the focus is gone: the title of the page takes it.
		await waitFor(async () => {
			await expect(canvas.getByRole("heading", { level: 1 })).toHaveFocus();
		});
	},
});

/** "Save mine" sends the text of this admin again, over what the other admin saved. */
export const SaveMineOverTheirs = meta.story({
	render: (args) => <DraftHost {...args} firstSave={() => ({ conflict: "CHANGED" })} />,
	play: async ({ args, canvas }) => {
		const summary = await saveAChange(canvas);
		await userEvent.click(await canvas.findByRole("button", { name: "Save mine" }));

		await expect(args.onSaveOver).toHaveBeenCalledWith({ ...practiceText, summary: "My summary." });
		await waitFor(async () => {
			await expect(canvas.queryByText(/saved this draft/u)).toBeNull();
		});
		await expect(summary).toHaveValue("My summary.");
		await expect(canvas.getByRole("button", { name: "Save draft" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

let firstSaveAnswer = deferred();

/** The fields wait while a save runs. The focus then is where it was: in the field, or on the button. */
export const SaveKeepsTheFocus = meta.story({
	render: (args) => (
		<DraftHost
			{...args}
			firstSave={async ({ content }) => {
				await firstSaveAnswer.promise;
				return { saved: content };
			}}
		/>
	),
	beforeEach: () => {
		firstSaveAnswer = deferred();
	},
	play: async ({ args, canvas }) => {
		const name = canvas.getByRole("textbox", { name: "Name" });
		await userEvent.type(name, " again{Enter}");
		await waitFor(async () => expect(name).toBeDisabled());
		firstSaveAnswer.resolve();
		await waitFor(async () => expect(name).toHaveFocus());

		await userEvent.type(canvas.getByRole("textbox", { name: "Summary" }), " More.");
		const save = canvas.getByRole("button", { name: "Save draft" });
		await userEvent.click(save);
		await waitFor(async () => expect(args.onSaveDraft).toHaveBeenCalledTimes(2));
		await waitFor(async () => expect(save).toHaveAttribute("aria-disabled", "true"));
		await expect(save).toHaveFocus();
	},
});

/** Another admin published or discarded the draft. The text of this admin can start a new draft. */
export const DraftIsGone = meta.story({
	render: (args) => <DraftHost {...args} firstSave={() => ({ conflict: "GONE" })} />,
	play: async ({ args, canvas }) => {
		const summary = await saveAChange(canvas);
		const title = await canvas.findByText("This draft is no longer there");
		await expect(title.closest("[data-slot=alert]")).toHaveTextContent(
			"Another admin published or discarded it. Your text is still here, and it is not saved.",
		);
		await expect(canvas.getByRole("button", { name: "Load the published text" })).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Save as a new draft" }));
		await expect(args.onSaveOver).toHaveBeenCalledWith({ ...practiceText, summary: "My summary." });
		await waitFor(async () => {
			await expect(canvas.queryByText("This draft is no longer there")).toBeNull();
		});
		await expect(summary).toHaveValue("My summary.");
	},
});

/** The other way out of a draft that is gone: the page reads again and shows what the server holds. */
export const LoadThePublishedText = meta.story({
	render: (args) => <DraftHost {...args} firstSave={() => ({ conflict: "GONE" })} />,
	play: async ({ args, canvas }) => {
		const summary = await saveAChange(canvas);
		await userEvent.click(await canvas.findByRole("button", { name: "Load the published text" }));

		await expect(args.onLoadLatest).toHaveBeenCalledOnce();
		await waitFor(async () => {
			await expect(summary).toHaveValue("Grace wrote this summary.");
		});
		await expect(canvas.queryByText("This draft is no longer there")).toBeNull();
		await expect(canvas.getByText("Members see this text.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Publish" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.queryByRole("button", { name: "Discard draft" })).toBeNull();
	},
});

/**
 * No draft was open, and another admin published a text before the first save. The page keeps the
 * text of this admin. It starts a draft with it, or it loads the text that is in use now.
 */
export const AnotherVersionInUse = meta.story({
	render: (args) => (
		<DraftHost {...args} entry={published} firstSave={() => ({ conflict: "OTHER_VERSION" })} />
	),
	play: async ({ canvas }) => {
		const summary = await saveAChange(canvas);
		const title = await canvas.findByText("Another text is in use now");
		await expect(title.closest("[data-slot=alert]")).toHaveTextContent(
			"Another version came into use after you started to write. Your text is still here, and it is not saved.",
		);
		await expect(summary).toHaveValue("My summary.");
		await expect(canvas.getByRole("button", { name: "Save as a new draft" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Load the published text" })).toBeVisible();
	},
});

/** The answer that a play holds back, so the story shows the page while the write runs. */
let held = deferred<SaveAnswer>();

/**
 * A change, its save on the way, a save that failed, and the second try. The text stays through all
 * of it, and it counts as saved only when the server took it.
 */
export const SaveFailsThenWorks = meta.story({
	render: (args) => (
		<DraftHost
			{...args}
			firstSave={async () => {
				held = deferred<SaveAnswer>();
				return held.promise;
			}}
		/>
	),
	play: async ({ canvas }) => {
		const summary = await saveAChange(canvas);
		const save = canvas.getByRole("button", { name: "Save draft" });
		await expect(save).toHaveAttribute("aria-busy", "true");
		await expect(summary).toBeDisabled();

		held.resolve({ failed: true });
		await waitFor(async () => {
			await expect(save).not.toHaveAttribute("aria-disabled", "true");
		});
		await expect(summary).toHaveValue("My summary.");
		await expect(canvas.getByText("You have changes that are not saved.")).toBeVisible();

		await userEvent.click(save);
		await waitFor(async () => {
			await expect(save).toHaveAttribute("aria-disabled", "true");
		});
		await expect(summary).toHaveValue("My summary.");
		await expect(canvas.queryByText("You have changes that are not saved.")).toBeNull();
	},
});

/** Discarding a draft asks first, because the draft does not come back. */
export const DiscardTheDraft = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Discard draft" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(
			dialog.getByRole("heading", { name: `Discard the draft of ${withDraft.name}?` }),
		).toBeVisible();
		await expect(args.onDiscardDraft).not.toHaveBeenCalled();

		await userEvent.click(dialog.getByRole("button", { name: "Discard draft" }));
		await expect(args.onDiscardDraft).toHaveBeenCalledWith(withDraft.draft?.revision);
	},
});

const neverPublished = entryByKey("pair-on-risky-changes");

/**
 * A practice that was never published. It has no version, and its menu offers only Delete, which asks
 * first. Its draft is the practice, so no button discards it.
 */
export const NeverPublished = meta.story({
	args: {
		state: {
			status: "ready",
			entry: neverPublished,
			content: { ...practiceText, name: neverPublished.name },
		},
		versions: { status: "ready", versions: [] },
	},
	play: async ({ args, canvas }) => {
		// Under the name, and beside Working together, which members do not see either.
		await expect(canvas.getAllByText("Not published")).toHaveLength(2);
		await expect(canvas.getByText("Practice that helps with Working together.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Publish" }).closest("form")).toHaveTextContent(
			/Draft saved 3 days ago.*\. Members do not see it\./u,
		);
		await expect(canvas.queryByRole("button", { name: "Discard draft" })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Versions" })).toBeNull();

		const menu = await openMenu(neverPublished.name);
		await expect(menu.getAllByRole("menuitem")).toHaveLength(1);
		await userEvent.click(menu.getByRole("menuitem", { name: "Delete" }));
		await expect(args.onDelete).not.toHaveBeenCalled();
		const question = within(await screen.findByRole("alertdialog"));
		await userEvent.click(question.getByRole("button", { name: "Delete practice" }));
		await expect(args.onDelete).toHaveBeenCalledWith(neverPublished);
	},
});

const archived = entryByKey("test-what-you-change");

/**
 * An archived practice is not on Learning, and what names it still opens it. It can come back, and it
 * cannot be deleted.
 */
export const Archived = meta.story({
	args: {
		state: {
			status: "ready",
			entry: archived,
			content: { ...practiceText, name: archived.name },
		},
	},
	play: async ({ args, canvas }) => {
		// Under the name, and beside Testing your changes, which is archived too.
		await expect(canvas.getAllByText("Archived")).toHaveLength(2);
		await expect(canvas.getByText("Practice that helps with Testing your changes.")).toBeVisible();
		await expect(canvas.getByText(/^This is the published text\./u)).toBeVisible();

		const menu = await openMenu(archived.name);
		await expect(menu.queryByRole("menuitem", { name: "Delete" })).toBeNull();
		await userEvent.click(menu.getByRole("menuitem", { name: "Restore" }));
		await expect(args.onSetState).toHaveBeenCalledWith(archived, "ACTIVE");
	},
});

const competency = entryByKey("working-together");

/** A competency helps with nothing, so only "What helps" shows. It may have no page. */
export const Competency = meta.story({
	args: {
		kindText: { page: () => "OPTIONAL" },
		state: {
			status: "ready",
			entry: competency,
			content: competencyText,
		},
		versions: { status: "ready", versions: [] },
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Competency.")).toBeVisible();
		await expect(canvas.getByRole("region", { name: "What helps" })).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "Helps with" })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Publish" }));
		await expect(args.onPublish).toHaveBeenCalledWith({
			content: competencyText,
			expectedRevision: competency.draft?.revision,
			currentVersion: null,
			changes: false,
		});
	},
});

/** A link is no part of the draft: it is saved at once, and the text stays as the admin wrote it. */
export const ChangeWhatItHelpsWith = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Name" }), "!");
		await userEvent.click(canvas.getByRole("button", { name: "Change what it helps with" }));
		const dialog = within(await screen.findByRole("dialog"));
		await expect(
			dialog.getByRole("checkbox", { name: "Limiting work to one thing" }),
		).toBeChecked();
		await userEvent.click(dialog.getByRole("checkbox", { name: "Writing maintainable code" }));
		await userEvent.click(dialog.getByRole("button", { name: "Save" }));

		await expect(args.onSetLinks).toHaveBeenCalledWith(withDraft, "helpsWith", {
			from: ["limiting-work-to-one-thing"],
			to: ["limiting-work-to-one-thing", "writing-maintainable-code"],
		});
		await waitFor(async () => {
			await expect(screen.queryByRole("dialog")).toBeNull();
		});
		await expect(canvas.getByText("You have changes that are not saved.")).toBeVisible();
	},
});

/** The catalog has a newer text. The strip leads to the comparison, and the text stays until then. */
export const NewTextInTheCatalog = meta.story({
	args: {
		state: {
			status: "ready",
			entry: { ...published, releaseOffered: true },
			content: practiceText,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The catalog has a new text for this practice")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Compare" })).toHaveAttribute(
			"href",
			"?page=release",
		);
	},
});

/** While a write is on its way, the text and every other write wait. */
export const Saving = meta.story({
	args: { pending: "SAVE" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Name" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Save draft" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Publish" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Use this version 2" })).toBeDisabled();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** A long name wraps in the header, in the place line and in the versions. */
export const LongNames = meta.story({
	args: {
		state: {
			status: "ready",
			entry: {
				...withDraft,
				name: longName,
				releaseOffered: true,
				helpsWith: managedEntries
					.slice(0, 3)
					.map((ref) => ({ ...ref, name: `${ref.name}: ${longName}` })),
			},
			content: { ...practiceText, name: longName, summary: longName },
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" }, versions: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading the text" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to Learning" })).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
		versions: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load this text");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

/** The server refuses a reader who is no admin of this workspace. Retry would not change that. */
export const NoPermission = meta.story({
	args: {
		state: { status: "error", error: { status: 403 }, pending: false, onRetry: fn() },
		versions: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});
