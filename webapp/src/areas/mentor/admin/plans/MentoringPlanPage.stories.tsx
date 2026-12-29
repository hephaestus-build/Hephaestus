import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { withStandardPage } from "@/stories/decorators";

import {
	DRAFT_PLAN,
	NEW_PLAN,
	PLAN_WITH_PROBLEMS,
	PUBLISHED_PLAN,
	TIMELINES,
	VERSIONS,
	WITHDRAWN_PLAN,
} from "./fixtures";
import { MentoringPlanPage, type MentoringPlanReady } from "./MentoringPlanPage";

const READY: MentoringPlanReady & { status: "ready" } = {
	status: "ready",
	plan: DRAFT_PLAN,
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
	component: MentoringPlanPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		back: (
			<PageBack
				parent={{ path: "/w/acme/admin/mentoring-plans", name: PAGE_LABELS["mentoring-plans"] }}
			/>
		),
		state: READY,
	},
});

/** A complete draft that was never published. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Publish plan" })).toBeEnabled();
		await expect(canvas.getByRole("region", { name: "Status" })).toHaveTextContent("Draft");
		await expect(canvas.getByText(/Plans do not send messages yet/u)).toBeVisible();
	},
});

/** A plan right after it got its name: every missing field says what it needs. */
export const NewPlan = meta.story({
	args: { state: { ...READY, plan: NEW_PLAN, preview: { status: "problems" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Goal" })).toHaveAccessibleDescription(
			"Say what people work toward.",
		);
		await expect(canvas.getByText(/Fix the problems in the draft and save it/u)).toBeVisible();
	},
});

/** Each problem shows beside its field. One that belongs to no field shows above the publish button. */
export const Problems = meta.story({
	args: { state: { ...READY, plan: PLAN_WITH_PROBLEMS, preview: { status: "problems" } } },
	play: async ({ canvas, userEvent }) => {
		const demo = within(canvas.getByRole("group", { name: "Milestone 1" }));
		await expect(demo.getByText(/must be between the start and the end/u)).toBeVisible();
		await expect(canvas.getByText("This version of the plan needs one more thing.")).toBeVisible();
		await userEvent.click(canvas.getByRole("link", { name: "Choose a day of the week." }));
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
			plan: {
				...DRAFT_PLAN,
				draft: { ...DRAFT_PLAN.draft, moments: [{ type: "WEEKLY", key: "weekly", day: "MONDAY" }] },
				problems: [{ field: "moments[0].time", message: "Say at what time." }],
			},
			preview: { status: "problems" },
		},
	},
	play: async ({ canvas, userEvent }) => {
		const moment = within(canvas.getByRole("group", { name: /^Moment 1/u }));
		await userEvent.click(canvas.getByRole("link", { name: "Say at what time." }));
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
		await expect(canvas.getByText(/The preview uses the last saved draft/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Publish plan" })).toHaveAccessibleDescription(
			/Save the draft first/u,
		);
		await userEvent.click(canvas.getByRole("button", { name: "Discard changes" }));
		await expect(canvas.queryByText(/The preview uses the last saved draft/u)).toBeNull();
	},
});

/** Another admin changed the plan before this one saved. What was typed here is still in the form. */
export const Conflict = meta.story({
	args: { state: { ...READY, saveWasStale: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Name" }), " 2027");
		await expect(canvas.getByText("Someone else changed this plan")).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: "Name" })).toHaveValue(
			"Final project plan 2027",
		);
	},
});

export const Published = meta.story({
	args: {
		state: {
			...READY,
			plan: { ...PUBLISHED_PLAN, contact: { accountId: "1", name: "Ada Lovelace" } },
			versions: { status: "ready", versions: VERSIONS },
		},
	},
	play: async ({ canvas }) => {
		const contact = within(canvas.getByRole("region", { name: "Plan contact" }));
		await expect(contact.getByText("Ada Lovelace")).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "After joining" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Every week" })).toBeVisible();
		await expect(contact.getByRole("button", { name: "Change contact" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "More plan actions" })).toBeEnabled();
		await expect(canvas.queryByRole("button", { name: /Publish/u })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Read version 2" })).toBeVisible();
	},
});

/** The draft went further than the published version, which people keep until the changes are published. */
export const PublishedWithUnpublishedChanges = meta.story({
	args: {
		state: {
			...READY,
			plan: { ...PUBLISHED_PLAN, unpublishedChanges: true },
			versions: { status: "ready", versions: VERSIONS },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Publish changes" })).toBeEnabled();
		await expect(canvas.getByText(/The draft has unpublished changes/u)).toBeVisible();
	},
});

export const Withdrawn = meta.story({
	args: {
		state: {
			...READY,
			plan: WITHDRAWN_PLAN,
			versions: { status: "ready", versions: VERSIONS },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Publish again" })).toBeEnabled();
		await expect(canvas.getByRole("region", { name: "Status" })).toHaveTextContent("Withdrawn");
	},
});

/** A plan for named people that names nobody cannot be published. */
export const NobodyNamed = meta.story({
	args: { state: { ...READY, plan: { ...DRAFT_PLAN, audience: "NAMED_PEOPLE" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Publish plan" })).toHaveAccessibleDescription(
			/Select at least one member/u,
		);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});
