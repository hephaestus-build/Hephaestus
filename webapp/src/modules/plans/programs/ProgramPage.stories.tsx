import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { withStandardPage } from "@/stories/decorators";

import {
	DRAFT_PROGRAM,
	NEW_PROGRAM,
	PROGRAM_WITH_PROBLEMS,
	PUBLISHED_PROGRAM,
	TIMELINES,
	VERSIONS,
	WITHDRAWN_PROGRAM,
} from "./program-examples";
import { ProgramPage, type ProgramReady } from "./ProgramPage";

const READY: ProgramReady & { status: "ready" } = {
	status: "ready",
	program: DRAFT_PROGRAM,
	preview: { status: "ready", timelines: TIMELINES },
	versions: { status: "ready", versions: [] },
	saveWasStale: false,
	onSave: fn(),
	onDiscard: fn(),
	onPublish: fn(),
	onWithdraw: fn(),
	onDelete: fn().mockResolvedValue(undefined),
	onChangeAudience: fn(),
	onChangeContact: fn(),
	onReadVersion: fn(),
};

const meta = preview.meta({
	decorators: [withStandardPage],
	component: ProgramPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		back: (
			<PageBack parent={{ path: "/w/acme/admin/plans/programs", name: PAGE_LABELS.programs }} />
		),
		state: READY,
	},
});

/** A complete draft that was never published. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Publish program" })).toBeEnabled();
		await expect(canvas.getByText(/Hephaestus does not notify members/u)).toBeVisible();
		await expect(canvas.getByText(/does not write at the moments of a program yet/u)).toBeVisible();
	},
});

/** A program right after it got its name: every missing field says what it needs. */
export const NewProgram = meta.story({
	args: { state: { ...READY, program: NEW_PROGRAM, preview: { status: "problems" } } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("textbox", { name: "What people work toward" }),
		).toHaveAccessibleDescription("Say what people work toward.");
		await expect(canvas.getByText(/There is no preview yet/u)).toBeVisible();
	},
});

/** Each problem shows beside its field. One that belongs to no field shows above the publish button. */
export const Problems = meta.story({
	args: { state: { ...READY, program: PROGRAM_WITH_PROBLEMS, preview: { status: "problems" } } },
	play: async ({ canvas, userEvent }) => {
		const demo = within(canvas.getByRole("group", { name: "Step 1" }));
		await expect(demo.getByText(/must be between the start and the end/u)).toBeVisible();
		await expect(
			canvas.getByText("This version of the program needs one more thing."),
		).toBeVisible();
		await userEvent.click(
			canvas.getByRole("link", { name: "Moment 2: Choose a day of the week." }),
		);
		await waitFor(async () => expect(canvas.getByRole("combobox", { name: "Day" })).toHaveFocus());
		// A date input is a group of parts, and its first part takes the focus.
		await userEvent.click(
			canvas.getByRole("link", { name: /must be between the start and the end/u }),
		);
		await waitFor(async () => expect(demo.getAllByRole("spinbutton")[0]).toHaveFocus());
	},
});

/** The error link opens the first editable part of a time. Type the correction without another click. */
export const MissingTime = meta.story({
	args: {
		state: {
			...READY,
			program: {
				...DRAFT_PROGRAM,
				draft: {
					...DRAFT_PROGRAM.draft,
					moments: [{ type: "WEEKLY", key: "weekly", day: "MONDAY" }],
				},
				problems: [{ field: "moments[0].time", message: "Say at what time." }],
			},
			preview: { status: "problems" },
		},
	},
	play: async ({ canvas, userEvent }) => {
		const moment = within(canvas.getByRole("group", { name: /^Moment 1/u }));
		await userEvent.click(canvas.getByRole("link", { name: "Moment 1: Say at what time." }));
		const hour = moment.getByRole("spinbutton", { name: "hour" });
		await waitFor(async () => expect(hour).toHaveFocus());
		await userEvent.keyboard("1430");
		await expect(hour).toHaveValue("14");
		await expect(moment.getByRole("spinbutton", { name: "minute" })).toHaveValue("30");
	},
});

/** Unsaved changes: the preview is out of date, and only a saved draft can be published. */
export const UnsavedChanges = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Name" }), " 2027");
		await expect(canvas.getByText(/without your unsaved changes/u)).toBeVisible();
		await expect(
			canvas.getByRole("button", { name: "Publish program" }),
		).toHaveAccessibleDescription(/Save the draft first/u);
		await userEvent.click(canvas.getByRole("button", { name: "Discard changes" }));
		await expect(canvas.queryByText(/without your unsaved changes/u)).toBeNull();
	},
});

/** Another admin changed the program before this one saved. What was typed here is still in the form. */
export const Conflict = meta.story({
	args: { state: { ...READY, saveWasStale: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Name" }), " 2027");
		await expect(
			canvas.getByText("Somebody changed this program while you edited it"),
		).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: "Name" })).toHaveValue("Final project 2027");
	},
});

export const Published = meta.story({
	args: {
		state: {
			...READY,
			program: { ...PUBLISHED_PROGRAM, contact: { accountId: "1", name: "Ada Lovelace" } },
			versions: { status: "ready", versions: VERSIONS },
		},
	},
	play: async ({ canvas }) => {
		const contact = within(canvas.getByRole("region", { name: "Person to ask" }));
		await expect(contact.getByText("Ada Lovelace")).toBeVisible();
		await expect(contact.getByRole("button", { name: "Change person" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Withdraw program" })).toBeEnabled();
		await expect(canvas.queryByRole("button", { name: /Publish/u })).toBeNull();
		const versions = within(canvas.getByRole("region", { name: "Published versions" }));
		await expect(versions.getAllByRole("listitem")[0]).toHaveTextContent(
			/Version 2, .*written by Ada Lovelace \(published now\)/u,
		);
	},
});

/** The draft went further than the published version, which people keep until the changes are published. */
export const PublishedWithUnpublishedChanges = meta.story({
	args: {
		state: {
			...READY,
			program: { ...PUBLISHED_PROGRAM, unpublishedChanges: true },
			versions: { status: "ready", versions: VERSIONS },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Publish changes" })).toBeEnabled();
		await expect(canvas.getByText(/The draft has changes that are not published/u)).toBeVisible();
	},
});

export const Withdrawn = meta.story({
	args: {
		state: {
			...READY,
			program: WITHDRAWN_PROGRAM,
			versions: { status: "ready", versions: VERSIONS },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Publish again" })).toBeEnabled();
		await expect(canvas.queryByText(/published now/u)).toBeNull();
	},
});

/** A program for named people that names nobody cannot be published. */
export const NobodyNamed = meta.story({
	args: { state: { ...READY, program: { ...DRAFT_PROGRAM, audience: "NAMED_PEOPLE" } } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Publish program" }),
		).toHaveAccessibleDescription(/Name at least one person first/u);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});
