import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";

import { type PlannedPractice, PlannedPracticeList } from "./PlannedPracticeList";

const NO_RESULTS = { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 };

const NAMES = {
	"explains-why": "Explains why the change is needed",
	"tests-new-behavior": "Tests cover the new behavior",
	"one-change": "Keeps the change to one topic",
	"no-secrets": "Keeps secrets out of the repository",
	"clear-errors": "Error messages say what to do next",
	"links-the-issue": "Links the issue that the change closes",
};

function practice(
	practiceSlug: keyof typeof NAMES,
	values: Partial<Omit<PlannedPractice, "practiceSlug" | "practiceName">>,
): PlannedPractice {
	return {
		practiceSlug,
		practiceName: NAMES[practiceSlug],
		status: "DONE",
		results: NO_RESULTS,
		reason: null,
		calls: null,
		startedMs: null,
		durationMs: null,
		...values,
	};
}

const MET = { ...NO_RESULTS, met: 1 };
const NOT_MET = { ...NO_RESULTS, notMet: 1 };

function groupOf(heading: HTMLElement) {
	const body = heading.closest("tbody");
	if (body === null) {
		throw new Error("The heading stands in no group");
	}
	return within(body);
}

const meta = preview.meta({
	component: PlannedPracticeList,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		elapsedMs: 300_000,
		practices: [
			practice("explains-why", {
				results: NOT_MET,
				calls: 3,
				startedMs: 12_000,
				durationMs: 58_000,
			}),
			practice("tests-new-behavior", {
				results: MET,
				calls: 6,
				startedMs: 12_000,
				durationMs: 141_000,
			}),
			practice("one-change", { results: MET, calls: 2, startedMs: 14_000, durationMs: 33_000 }),
			practice("no-secrets", {
				results: { ...NO_RESULTS, doesNotApply: 1 },
				calls: 1,
				startedMs: 71_000,
				durationMs: 9000,
			}),
		],
		sharedSteps: [
			{ label: "Read the work", startedMs: 0, durationMs: 11_000 },
			{ label: "Write the feedback", startedMs: 160_000, durationMs: 140_000 },
		],
	},
});

export default meta;

/** Practices run side by side, so their bars overlap. */
export const Finished = meta.story({
	play: async ({ canvas }) => {
		const row = canvas.getByRole("row", { name: /Tests cover the new behavior/u });
		await expect(within(row).getByText("Met")).toBeVisible();
		await expect(within(row).getByText("2 min")).toBeVisible();
		await expect(within(row).getByText("Started after 12 s")).toHaveClass("sr-only");
		await expect(
			canvas.getByText("The When column covers 5 min from the request for this review."),
		).toBeVisible();
	},
});

/** Each practice that waits already has its row. One that ended keeps its length while the review goes on. */
export const Running = meta.story({
	args: {
		elapsedMs: 60_000,
		sharedSteps: [{ label: "Read the work", startedMs: 0, durationMs: 11_000 }],
		practices: [
			practice("one-change", { results: MET, calls: 2, startedMs: 14_000, durationMs: 33_000 }),
			practice("explains-why", { status: "RUNNING", calls: 2, startedMs: 12_000 }),
			practice("clear-errors", {
				status: "RUNNING",
				calls: 1,
				startedMs: 12_000,
				durationMs: 21_000,
			}),
			practice("no-secrets", { status: "QUEUED" }),
			practice("tests-new-behavior", { status: "QUEUED" }),
		],
	},
	play: async ({ canvas }) => {
		const running = groupOf(canvas.getByRole("rowheader", { name: "Running (2)" }));
		await expect(running.getByText("48 s so far")).toBeVisible();
		await expect(running.getByText("21 s")).toBeVisible();
		await expect(
			groupOf(canvas.getByRole("rowheader", { name: "Queued (2)" })).queryByText(/Started after/u),
		).toBeNull();
	},
});

/** Nothing ran yet, but the shared work already has its place on the time line. */
export const ReadingTheWork = meta.story({
	args: {
		elapsedMs: 8000,
		sharedSteps: [{ label: "Read the work", startedMs: 0, durationMs: null }],
		practices: [
			practice("explains-why", { status: "QUEUED" }),
			practice("one-change", { status: "QUEUED" }),
		],
	},
	play: async ({ canvas }) => {
		const row = canvas.getByRole("row", { name: /Read the work/u });
		await expect(within(row).getByText("8 s so far")).toBeVisible();
	},
});

/** The reason that all practices of a group share stands once, and a column that would stay empty is left out. */
export const MostlyWithheld = meta.story({
	args: {
		sharedSteps: [],
		practices: [
			practice("explains-why", { results: NOT_MET }),
			...(["tests-new-behavior", "one-change", "no-secrets"] as const).map((slug) =>
				practice(slug, {
					status: "WITHHELD",
					reason: "The AI budget of the workspace was used up.",
				}),
			),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("The AI budget of the workspace was used up.")).toHaveLength(
			1,
		);
		await expect(
			canvas.getAllByRole("columnheader").map((column) => column.textContent),
		).toStrictEqual(["Practice", "Observation"]);
		await expect(
			canvas.getByText("A practice without a time has not run, or its time is not stored."),
		).toBeVisible();
	},
});

/** Different reasons stand on their own rows, and a stopped practice keeps the time that it took. */
export const FailedAndWithheld = meta.story({
	args: {
		practices: [
			practice("explains-why", {
				status: "FAILED",
				reason: "The practice script ran out of time.",
				calls: 9,
				startedMs: 12_000,
				durationMs: 240_000,
			}),
			practice("links-the-issue", {
				status: "WITHHELD",
				reason: "The issue could not be read.",
			}),
			practice("clear-errors", {
				status: "WITHHELD",
				reason: "The files of the change could not be read.",
			}),
			practice("one-change", { results: MET, calls: 2, startedMs: 14_000, durationMs: 33_000 }),
		],
	},
	play: async ({ canvas }) => {
		const withheld = groupOf(canvas.getByRole("rowheader", { name: "Withheld (2)" }));
		await expect(withheld.getByText("The issue could not be read.")).toBeVisible();
		await expect(withheld.getByText("The files of the change could not be read.")).toBeVisible();
		await expect(
			groupOf(canvas.getByRole("rowheader", { name: "Failed (1)" })).getByText("4 min"),
		).toBeVisible();
	},
});

/** What is missing stays empty, and a start without an end still says when it was. */
export const PartsMissing = meta.story({
	args: {
		practices: [
			practice("tests-new-behavior", { status: "FAILED", startedMs: 12_000 }),
			practice("explains-why", {
				results: NOT_MET,
				reason: "An earlier review of the same version made this observation.",
			}),
			practice("one-change", { results: MET, calls: 2, startedMs: 14_000, durationMs: 33_000 }),
		],
	},
	play: async ({ canvas }) => {
		const failed = groupOf(canvas.getByRole("rowheader", { name: "Failed (1)" }));
		await expect(failed.getByText("The reason is not known.")).toBeVisible();
		await expect(failed.getByText("Started after 12 s")).not.toHaveClass("sr-only");
		await expect(
			canvas.getByText(/A practice without a time has not run, or its time is not stored\./u),
		).toBeVisible();
	},
});

/** A newer server can send statuses outside this build's generated union. */
export const UnknownStatus = meta.story({
	args: {
		practices: [
			practice("one-change", {
				// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- Simulate a newer server value outside this build's generated union.
				status: "FUTURE_STATUS" as PlannedPractice["status"],
			}),
			practice("explains-why", {
				// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- Simulate a newer server value outside this build's generated union.
				status: "OTHER_FUTURE_STATUS" as PlannedPractice["status"],
			}),
		],
	},
	play: async ({ canvas }) => {
		await expect(
			groupOf(canvas.getByRole("rowheader", { name: "Unknown (2)" })).getAllByRole("row"),
		).toHaveLength(3);
	},
});

/** When a practice read several files, its row counts the observations of each outcome. */
export const SeveralFiles = meta.story({
	args: {
		practices: [
			practice("clear-errors", {
				results: { met: 14, notMet: 3, doesNotApply: 0, couldNotDetermine: 1 },
				calls: 41,
				startedMs: 12_000,
				durationMs: 190_000,
			}),
			practice("no-secrets", { reason: "The observation had no proof in the work.", calls: 1 }),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("3 not met")).toBeVisible();
		await expect(canvas.getByText("No observation")).toBeVisible();
	},
});

/** A practice name can open the practice. */
export const WithLinks = meta.story({
	args: { practiceLink: (slug) => <a href={`#${slug}`} /> },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Explains why the change is needed" }),
		).toHaveAttribute("href", "#explains-why");
	},
});

export const NothingPlanned = meta.story({ args: { practices: [], sharedSteps: [] } });

/** On a phone, the table scrolls beside the pinned practice names, and the page does not. */
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Every planned practice" })).toBeVisible();
		await expectNoPageOverflow();
		await expectTablesScrollInPlace(document, { expectOverflow: true });
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
