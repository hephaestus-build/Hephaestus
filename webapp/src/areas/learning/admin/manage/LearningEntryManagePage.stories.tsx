import { useState } from "react";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";

import type { DraftConflict, DraftContent } from "./learning-api";
import {
	competencyText,
	entryByKey,
	entryVersions,
	managedEntries,
	otherAdmin,
	practiceText,
} from "./learning-fixtures";
import {
	LearningEntryManagePage,
	type LearningEntryManagePageProps,
} from "./LearningEntryManagePage";

/** An ACTIVE practice that the workspace changed, with a draft that Ada Lovelace saved. */
const withDraft = entryByKey("keep-each-commit-to-one-logical-change");
const published = entryByKey("keep-the-change-reviewable");
const competencies = managedEntries.filter((entry) => entry.kind === "COMPETENCY");

const meta = preview.meta({
	component: LearningEntryManagePage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		back: <PageBackLink render={<a href="?page=learning" />}>Back to Learning</PageBackLink>,
		state: { status: "ready", entry: withDraft, content: practiceText },
		versions: { status: "ready", versions: entryVersions },
		competencies,
		pending: null,
		pendingVersion: null,
		conflict: null,
		refusal: null,
		releaseLink: <a href="?page=release" />,
		onSaveDraft: fn(),
		onPublish: fn(),
		onDiscardDraft: fn(),
		onSaveOver: fn(),
		onLoadLatest: fn(),
		onSetCompetencies: fn(async () => true),
		onSetState: fn(),
		onDelete: fn(),
		onUseVersion: fn(),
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
		await expect(canvas.getByText("Practice under Limiting work to one thing.")).toBeVisible();
		await expect(canvas.getByText("Changed here")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Publish" }).closest("form")).toHaveTextContent(
			/Draft saved .* by Ada Lovelace\. Members see the published text until you publish this one\./u,
		);
		await expect(canvas.getByRole("button", { name: "Publish" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Save draft" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Discard draft" })).toBeEnabled();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(4);
	},
});

/** Without a draft and without a change there is nothing to save, publish or discard. */
export const PublishedText = meta.story({
	args: { state: { status: "ready", entry: published, content: practiceText } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Members see this text.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Publish" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Save draft" })).toBeDisabled();
		await expect(canvas.queryByRole("button", { name: "Discard draft" })).toBeNull();
	},
});

/** The first change says that it is not saved. Save draft sends the whole text. */
export const SaveADraft = meta.story({
	args: { state: { status: "ready", entry: published, content: practiceText } },
	play: async ({ args, canvas }) => {
		const summary = canvas.getByRole("textbox", { name: "Summary" });
		await userEvent.clear(summary);
		await userEvent.type(summary, "One commit, one change.");
		await expect(canvas.getByText("You have changes that are not saved.")).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(args.onSaveDraft).toHaveBeenCalledWith({
			...practiceText,
			summary: "One commit, one change.",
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
			...practiceText,
			name: `${practiceText.name} at a time`,
		});
	},
});

/** A text back at what the server holds is no change: nothing asks to be saved. */
export const ChangeTakenBack = meta.story({
	args: { state: { status: "ready", entry: published, content: practiceText } },
	play: async ({ canvas }) => {
		const name = canvas.getByRole("textbox", { name: "Name" });
		await userEvent.type(name, "!");
		await expect(canvas.getByRole("button", { name: "Save draft" })).toBeEnabled();
		await userEvent.type(name, "{Backspace}");
		await expect(canvas.getByRole("button", { name: "Save draft" })).toBeDisabled();
		await expect(canvas.getByText("Members see this text.")).toBeVisible();
	},
});

/**
 * A draft holds unfinished work: without a summary and a page it is saved. The bar says what the
 * text still needs, and Publish refuses it with a link to each field.
 */
export const UnfinishedDraft = meta.story({
	play: async ({ args, canvas }) => {
		const summary = canvas.getByRole("textbox", { name: "Summary" });
		await userEvent.clear(summary);
		await userEvent.clear(canvas.getByRole("textbox", { name: "Page" }));
		await expect(
			canvas.getByText(
				"To publish, it still needs a summary, a page and a place in the page for split-order.svg.",
			),
		).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(args.onSaveDraft).toHaveBeenCalledWith({
			...practiceText,
			summary: "",
			page: null,
		});

		await userEvent.click(canvas.getByRole("button", { name: "Publish" }));
		await expect(canvas.getByRole("heading", { name: "There are 3 problems" })).toBeVisible();
		await expect(summary).toHaveAccessibleDescription(expect.stringContaining("Enter a summary."));
		await expect(summary).toHaveFocus();
		await expect(
			canvas.getByRole("link", { name: "Write the page. Only a competency can have none." }),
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
			content: { ...practiceText, page: "![Describe the picture](split-order.svg)" },
		},
	},
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByText("To publish, it still needs a description of each picture."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Publish" }));
		await expect(
			canvas.getByRole("link", {
				name: "Replace “Describe the picture” with what the picture shows.",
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
		await expect(canvas.getByRole("button", { name: "Publish" })).toBeEnabled();
	},
});

const theirs: DraftContent = { ...practiceText, summary: "Grace wrote this summary." };

/** A host that answers the first save with a conflict, as the server does when a second admin was faster. */
function SecondAdminHost(
	props: LearningEntryManagePageProps & { reason: DraftConflict["reason"] },
) {
	const [content, setContent] = useState(practiceText);
	const [conflict, setConflict] = useState<DraftConflict | null>(null);
	return (
		<LearningEntryManagePage
			{...props}
			state={{ status: "ready", entry: withDraft, content }}
			conflict={conflict}
			onSaveDraft={(text) => {
				props.onSaveDraft(text);
				setConflict({
					reason: props.reason,
					updatedBy: otherAdmin,
					updatedAt: minutesBefore(5),
				});
			}}
			onSaveOver={(text) => {
				props.onSaveOver(text);
				setContent(text);
				setConflict(null);
			}}
			onLoadLatest={() => {
				props.onLoadLatest();
				setContent(theirs);
				setConflict(null);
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
	render: (args) => <SecondAdminHost {...args} reason="CHANGED" />,
	play: async ({ args, canvas }) => {
		const summary = await saveAChange(canvas);

		const alert = await canvas.findByRole("alert");
		await expect(alert).toHaveTextContent(/Grace Hopper saved this draft 5 minutes ago/u);
		await expect(alert).toHaveTextContent("Your text is still here, and it is not saved.");
		await expect(summary).toHaveValue("My summary.");
		await expect(canvas.queryByRole("button", { name: "Save draft" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Publish" })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Load theirs" }));
		await expect(args.onLoadLatest).toHaveBeenCalledOnce();
		await expect(summary).toHaveValue("Grace wrote this summary.");
		await expect(canvas.getByRole("button", { name: "Save draft" })).toBeDisabled();
	},
});

/** "Save mine" sends the text of this admin again, over what the other admin saved. */
export const SaveMineOverTheirs = meta.story({
	render: (args) => <SecondAdminHost {...args} reason="CHANGED" />,
	play: async ({ args, canvas }) => {
		const summary = await saveAChange(canvas);
		await userEvent.click(await canvas.findByRole("button", { name: "Save mine" }));

		await expect(args.onSaveOver).toHaveBeenCalledWith({ ...practiceText, summary: "My summary." });
		await expect(summary).toHaveValue("My summary.");
		await expect(canvas.queryByText(/saved this draft/u)).toBeNull();
		await expect(canvas.getByRole("button", { name: "Save draft" })).toBeDisabled();
	},
});

/** Another admin published or discarded the draft. The text of this admin can start a new draft. */
export const DraftIsGone = meta.story({
	render: (args) => <SecondAdminHost {...args} reason="GONE" />,
	play: async ({ canvas }) => {
		await saveAChange(canvas);
		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			"This draft is no longer there",
		);
		await expect(canvas.getByRole("button", { name: "Save as a new draft" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Load the published text" })).toBeVisible();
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
		await expect(args.onDiscardDraft).toHaveBeenCalledOnce();
	},
});

const neverPublished = entryByKey("pair-on-risky-changes");

/**
 * A practice that was never published. It has no version, and nothing names it, so its menu offers
 * only Delete. Its draft is the practice, so no button discards it.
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
		await expect(canvas.getByText("Not published")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Publish" }).closest("form")).toHaveTextContent(
			/Draft saved 3 days ago.*\. Members do not see it\./u,
		);
		await expect(canvas.queryByRole("button", { name: "Discard draft" })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Versions" })).toBeNull();

		const menu = await openMenu(neverPublished.name);
		await expect(menu.getAllByRole("menuitem")).toHaveLength(1);
		await userEvent.click(menu.getByRole("menuitem", { name: "Delete" }));
		await expect(args.onDelete).toHaveBeenCalledWith(neverPublished);
	},
});

const archived = entryByKey("test-what-you-change");

/** An archived practice that a Check names: it can come back, and it cannot be deleted. */
export const Archived = meta.story({
	args: {
		state: { status: "ready", entry: archived, content: { ...practiceText, name: archived.name } },
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Archived")).toBeVisible();
		await expect(
			canvas.getByText("This is the published text. Members do not see it while it is archived."),
		).toBeVisible();

		const menu = await openMenu(archived.name);
		await expect(menu.queryByRole("menuitem", { name: "Delete" })).toBeNull();
		await userEvent.click(menu.getByRole("menuitem", { name: "Restore" }));
		await expect(args.onSetState).toHaveBeenCalledWith(archived, "ACTIVE");
	},
});

const competency = entryByKey("working-together");

/** A competency has no competencies to choose, and it may have no page. */
export const Competency = meta.story({
	args: {
		state: { status: "ready", entry: competency, content: competencyText },
		versions: { status: "ready", versions: [] },
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Competency with 1 practice.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Choose competencies" })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Publish" }));
		await expect(args.onPublish).toHaveBeenCalledWith(competencyText);
	},
});

/** The choice of competencies opens from the header, with the competencies of the practice marked. */
export const ChooseCompetencies = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Choose competencies" }));
		const dialog = within(await screen.findByRole("dialog"));
		await expect(
			dialog.getByRole("checkbox", { name: "Limiting work to one thing" }),
		).toBeChecked();
		await expect(
			dialog.getByRole("checkbox", { name: "Writing maintainable code" }),
		).not.toBeChecked();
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

/** While the draft is on its way, the text and every other write wait. */
export const Saving = meta.story({
	args: { pending: "SAVE" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Name" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Save draft" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Publish" })).toBeDisabled();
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
				competencies: competencies.map((ref) => ({ ...ref, name: `${ref.name}: ${longName}` })),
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
