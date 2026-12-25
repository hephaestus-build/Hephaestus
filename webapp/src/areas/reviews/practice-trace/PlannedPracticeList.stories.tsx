import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectNoPageOverflow,
	expectTablesScrollInPlace,
	horizontalScrollParentOf,
} from "@/stories/reflow";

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
const THREADS_NOT_READ =
	"The practice reads the review threads, and the provider did not return them.";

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
		// Withheld feedback is another thing, so the list says which one it means.
		await expect(canvas.getByText(/It says nothing about feedback\./u)).toBeVisible();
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
		await expect(failed.getByText("No reason is given.")).toBeVisible();
		await expect(failed.getByText("Started after 12 s")).not.toHaveClass("sr-only");
		await expect(
			canvas.getByText(
				/An empty cell means that the practice has not run, or that the value is not stored\./u,
			),
		).toBeVisible();
	},
});

/** The server keeps the outcomes of a personal review back, so the list may not say that there are none. */
export const PersonalReview = meta.story({
	args: {
		practices: [
			practice("explains-why", {
				results: null,
				calls: 3,
				startedMs: 12_000,
				durationMs: 58_000,
			}),
			practice("no-secrets", { status: "QUEUED", results: null }),
		],
	},
	play: async ({ canvas }) => {
		const ended = canvas.getByRole("row", { name: /Explains why the change is needed/u });
		await expect(within(ended).getByText("Private")).toBeVisible();
		await expect(canvas.getAllByText("Private")).toHaveLength(1);
		await expect(canvas.queryByText("No observation")).toBeNull();
		await expect(
			canvas.getByText(/Observations from personal reviews stay private\./u),
		).toBeVisible();
	},
});

/** A newer server can send statuses outside this build's generated union. */
export const UnknownStatus = meta.story({
	args: {
		sharedSteps: [],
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
		// Without those columns, nothing may speak of an empty cell.
		await expect(canvas.queryByText(/An empty cell/u)).toBeNull();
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
		await expect(canvas.getByText("The observation had no proof in the work.")).toBeVisible();
		await expect(canvas.queryByText("No observation")).toBeNull();
	},
});

/** A practice opens from its name, its observations from their outcome, and its problems from their own link. */
export const WithLinks = meta.story({
	args: {
		practiceLink: (slug) => <a href={`#${slug}`} />,
		outcomeLink: (slug, outcome) => <a href={`#${slug}-${outcome}`} />,
		problemsLink: (slug) => <a href={`#${slug}-problems`} />,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Explains why the change is needed" }),
		).toHaveAttribute("href", "#explains-why");
		await expect(
			canvas.getByRole("link", { name: "Not met, Explains why the change is needed" }),
		).toHaveAttribute("href", "#explains-why-NOT_MET");
		await expect(
			canvas
				.getAllByRole("link", { name: /^View problems, /u })
				.map((link) => link.getAttribute("href")),
		).toStrictEqual(["#explains-why-problems"]);
	},
});

export const NothingPlanned = meta.story({ args: { practices: [], sharedSteps: [] } });

/**
 * A phone shows the practice, its state and its observation first. The other columns scroll, and the
 * practice names and the group names stay.
 */
export const Phone = meta.story({
	args: {
		practices: [
			practice("links-the-issue", { status: "WITHHELD", reason: THREADS_NOT_READ }),
			practice("clear-errors", { status: "WITHHELD", reason: THREADS_NOT_READ }),
			practice("explains-why", {
				results: NOT_MET,
				calls: 3,
				startedMs: 12_000,
				durationMs: 58_000,
			}),
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement }) => {
		const table = canvas.getByRole("table", { name: "Every planned practice" });
		const scroller = horizontalScrollParentOf(table);
		const expectInView = async (element: HTMLElement) => {
			const view = scroller.getBoundingClientRect();
			const box = element.getBoundingClientRect();
			await expect(box.left).toBeGreaterThanOrEqual(view.left);
			await expect(box.right).toBeLessThanOrEqual(view.right);
		};
		const groupTexts = [
			canvas.getByText("Withheld (2)"),
			canvas.getByText(THREADS_NOT_READ),
			canvas.getByText("Done (1)"),
		];

		await expectNoPageOverflow();
		for (const element of [...groupTexts, canvas.getByText("Not met")]) {
			await expectInView(element);
		}

		await expectTablesScrollInPlace(canvasElement, { expectOverflow: true });
		for (const element of groupTexts) {
			await expectInView(element);
		}
		scroller.scrollLeft = 0;
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
