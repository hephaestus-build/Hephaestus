import { expect, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { AnswerUse } from "./AnswerUse";

const meta = preview.meta({
	component: AnswerUse,
	parameters: { layout: "padded" },
	args: {
		subject: "Hephaestus, 10:42, message 2",
		used: {
			recorded: true,
			cited: true,
			askedFromPage: true,
			refs: [],
			read: [
				{ kind: "CONTEXT_DOCUMENT", document: "USER", count: 1 },
				{ kind: "CONTEXT_DOCUMENT", document: "RESULTS_HISTORY", count: 1 },
				{ kind: "REPOSITORY", count: 1 },
				{ kind: "FILES", count: 2 },
				{ kind: "CONVERSATION_SEARCH", count: 1 },
			],
			couldNotCheck: [],
		},
	},
});

/**
 * Closed until opened. Opened, it counts what the answer read in the person's terms and names no repository, because a
 * name could outlive the person's access.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("button", {
			name: "What Hephaestus used (Hephaestus, 10:42, message 2)",
		});
		await expect(canvas.queryByText("Observations of your work")).toBeNull();
		await userEvent.click(trigger);
		await expect(
			canvas.getByText("The observations, problems and feedback that this answer links to"),
		).toBeVisible();
		await expect(canvas.getByText("Observations of your work")).toBeVisible();
		await expect(canvas.getByText("One repository")).toBeVisible();
		await expect(canvas.getByText("2 files")).toBeVisible();
		await expect(
			canvas.getByText(/It also read this conversation and the page you asked from\./u),
		).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "Sources" })).toBeNull();
	},
});

/**
 * The sources an answer used, in the order it first used them. The person's goal links to Personal goal, where they keep
 * it. No source shows a name: the wire carries none yet.
 */
export const Sources = meta.story({
	args: {
		used: {
			recorded: true,
			cited: true,
			askedFromPage: false,
			refs: [
				{ kind: "GOAL", available: true },
				{ kind: "WORK_ITEM", available: true },
				{ kind: "OBSERVATION", available: true },
				{ kind: "OBSERVATION", available: true },
				{ kind: "PROBLEM", available: true },
			],
			read: [{ kind: "CONTEXT_DOCUMENT", document: "RESULTS_HISTORY", count: 1 }],
			couldNotCheck: [],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		const sources = canvas.getByRole("region", { name: "Sources" });
		const items = within(sources).getAllByRole("listitem");
		await expect(items.map((item) => item.textContent)).toStrictEqual([
			"Your goal",
			"A version of your work",
			"An observation of your work",
			"An observation of your work",
			"A problem in your work",
		]);
		await expect(within(sources).getByRole("link", { name: "Your goal" })).toHaveAttribute(
			"href",
			"/our-work",
		);
	},
});

export const RecentWork = meta.story({
	args: {
		used: {
			recorded: true,
			cited: false,
			askedFromPage: false,
			refs: [],
			read: [{ kind: "CONTEXT_DOCUMENT", document: "RECENT_AUTHORED_WORK", count: 1 }],
			couldNotCheck: [{ kind: "CONTEXT_DOCUMENT", document: "MERGE_READINESS", count: 1 }],
		},
	},
	play: async ({ canvas, userEvent: interaction }) => {
		await interaction.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		await expect(canvas.getByText("Your recent work and issues")).toBeVisible();
		await expect(canvas.getByText("Your open work in detail")).toBeVisible();
	},
});

/** A forgotten goal and a source the person can no longer see keep their fixed words, never the name they had. */
export const SourcesNoLongerAvailable = meta.story({
	args: {
		used: {
			recorded: true,
			cited: false,
			askedFromPage: false,
			refs: [
				{ kind: "GOAL", available: false },
				{ kind: "OBSERVATION", available: false },
				{ kind: "PROBLEM", available: true },
			],
			read: [],
			couldNotCheck: [],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		const sources = canvas.getByRole("region", { name: "Sources" });
		await expect(within(sources).getByText("A goal that you have since forgotten")).toBeVisible();
		await expect(
			within(sources).getByText("An observation of your work, no longer available"),
		).toBeVisible();
		await expect(within(sources).getByText("A problem in your work")).toBeVisible();
		await expect(within(sources).queryByRole("link")).toBeNull();
		// The answer used sources, so the closing line does not claim that it opened nothing.
		await expect(canvas.queryByText(/opened nothing beyond/u)).toBeNull();
	},
});

/** A kind of source that this build does not know is "A source", never a guess. */
export const UnknownSourceKind = meta.story({
	args: {
		used: {
			recorded: false,
			cited: false,
			askedFromPage: false,
			refs: [{ kind: "A_KIND_FROM_A_NEWER_SERVER", available: true }],
			read: [],
			couldNotCheck: [],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		await expect(
			within(canvas.getByRole("region", { name: "Sources" })).getByText("A source"),
		).toBeVisible();
	},
});

/** A source that did not open, and a document with no known name, are listed apart from what the answer read. */
export const CouldNotCheck = meta.story({
	args: {
		used: {
			recorded: true,
			cited: false,
			askedFromPage: true,
			refs: [],
			read: [{ kind: "CONTEXT_DOCUMENT", document: "MERGE_READINESS", count: 1 }],
			couldNotCheck: [
				{ kind: "REPOSITORY", count: 1 },
				{ kind: "CONTEXT_DOCUMENT", count: 1 },
			],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		const couldNot = canvas.getByRole("region", { name: "Could not check" });
		await expect(couldNot).toHaveTextContent("One repository");
		await expect(couldNot).toHaveTextContent("Another document about your work");
		await expect(canvas.queryByRole("region", { name: "Cited" })).toBeNull();
	},
});

/** An answer that opened nothing says so, and does not pretend to list the conversation it read. */
export const NothingOpened = meta.story({
	args: {
		used: {
			recorded: true,
			cited: false,
			askedFromPage: true,
			read: [],
			couldNotCheck: [],
			refs: [],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		await expect(
			canvas.getByText(
				"Hephaestus opened nothing beyond this conversation and the page you asked from.",
			),
		).toBeVisible();
	},
});

/** A question asked in Slack has no app page, so the line names only the conversation. */
export const AskedInSlack = meta.story({
	args: {
		used: {
			recorded: true,
			cited: false,
			askedFromPage: false,
			refs: [],
			read: [{ kind: "COMMAND", count: 2 }],
			couldNotCheck: [],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		await expect(canvas.getByText("2 commands")).toBeVisible();
		await expect(canvas.getByText(/It also read this conversation\.$/u)).toBeVisible();
		await expect(canvas.queryByText(/the page you asked from/u)).toBeNull();
	},
});

/** An answer whose turn stored no entries says that nothing was recorded, and still says what it links to. */
export const NotRecorded = meta.story({
	args: {
		used: {
			recorded: false,
			cited: true,
			askedFromPage: false,
			read: [],
			couldNotCheck: [],
			refs: [],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		await expect(
			canvas.getByText("Hephaestus did not record what this answer used."),
		).toBeVisible();
		await expect(canvas.getByRole("region", { name: "Cited" })).toBeVisible();
	},
});

/** A kind or a document that this build does not know gets a neutral name, never a guess. */
export const UnknownKinds = meta.story({
	args: {
		used: {
			recorded: true,
			cited: false,
			askedFromPage: false,
			refs: [],
			read: [
				{ kind: "A_KIND_FROM_A_NEWER_SERVER", count: 1 },
				{ kind: "CONTEXT_DOCUMENT", document: "toString", count: 2 },
			],
			couldNotCheck: [],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		await expect(canvas.getByText("Other sources")).toBeVisible();
		await expect(canvas.getByText("2 other documents about your work")).toBeVisible();
	},
});

/** Every kind of source at once. */
export const ManySources = meta.story({
	args: {
		used: {
			recorded: true,
			cited: true,
			askedFromPage: true,
			refs: [],
			read: [
				{ kind: "CONTEXT_DOCUMENT", document: "RECENT_AUTHORED_WORK", count: 1 },
				{ kind: "CONTEXT_DOCUMENT", document: "DELIVERED_FEEDBACK", count: 1 },
				{ kind: "CONTEXT_DOCUMENT", document: "PREPARED_CONVERSATION_FEEDBACK", count: 1 },
				{ kind: "CONTEXT_DOCUMENT", document: "SLACK_CONVERSATIONS", count: 1 },
				{ kind: "REPOSITORY", count: 3 },
				{ kind: "FILES", count: 12 },
				{ kind: "COMMAND", count: 1 },
				{ kind: "CONVERSATION_SEARCH", count: 2 },
			],
			couldNotCheck: [{ kind: "CONTEXT_DOCUMENT", document: "OUTLINE_DOCS", count: 1 }],
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		await expect(canvas.getByText("3 repositories")).toBeVisible();
		await expect(canvas.getByText("One command")).toBeVisible();
		await expect(canvas.getByText("Slack threads you took part in")).toBeVisible();
		await expect(canvas.getByText("Team documentation")).toBeVisible();
	},
});

/** At 320 px the longest document name wraps inside the panel. */
export const PhoneWidth = meta.story({
	args: ManySources.input.args,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /What Hephaestus used/u }));
		await expect(
			canvas.getByText("Practice feedback prepared for this conversation"),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});
