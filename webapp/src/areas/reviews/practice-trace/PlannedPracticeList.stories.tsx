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
	args: {
		practices: [
			practice("explains-why", {
				results: NOT_MET,
			}),
			practice("tests-new-behavior", {
				results: MET,
			}),
			practice("one-change", { results: MET }),
			practice("no-secrets", {
				results: { ...NO_RESULTS, doesNotApply: 1 },
			}),
		],
	},
});

export default meta;

/** The reason that all practices of a group share stands once. */
export const MostlyWithheld = meta.story({
	args: {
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
		// Withheld feedback is another thing, so the list says which one it means.
		await expect(canvas.getByText(/It says nothing about feedback\./u)).toBeVisible();
	},
});

/** Different reasons stand on their own rows. */
export const FailedAndWithheld = meta.story({
	args: {
		practices: [
			practice("explains-why", {
				status: "FAILED",
				reason: "The review gave no usable answer for this practice.",
			}),
			practice("links-the-issue", {
				status: "WITHHELD",
				reason: "The issue could not be read.",
			}),
			practice("clear-errors", {
				status: "WITHHELD",
				reason: "The files of the change could not be read.",
			}),
			practice("one-change", { results: MET }),
		],
	},
	play: async ({ canvas }) => {
		const withheld = groupOf(canvas.getByRole("rowheader", { name: "Withheld (2)" }));
		await expect(withheld.getByText("The issue could not be read.")).toBeVisible();
		await expect(withheld.getByText("The files of the change could not be read.")).toBeVisible();
	},
});

/** A practice that stopped without a reason says so. */
export const NoReasonGiven = meta.story({
	args: {
		practices: [
			practice("tests-new-behavior", { status: "FAILED" }),
			practice("explains-why", {
				results: NOT_MET,
				reason: "An earlier review of the same version made this observation.",
			}),
			practice("one-change", { results: MET }),
		],
	},
	play: async ({ canvas }) => {
		const failed = groupOf(canvas.getByRole("rowheader", { name: "Failed (1)" }));
		await expect(failed.getByText("No reason is given.")).toBeVisible();
	},
});

/** The server keeps the outcomes of a personal review back, so the list may not say that there are none. */
export const PersonalReview = meta.story({
	args: {
		practices: [
			practice("explains-why", {
				results: null,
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
			}),
			practice("no-secrets", { reason: "The observation had no proof in the work." }),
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

export const NothingPlanned = meta.story({ args: { practices: [] } });

export const Phone = meta.story({
	args: {
		practices: [
			practice("links-the-issue", { status: "WITHHELD", reason: THREADS_NOT_READ }),
			practice("clear-errors", { status: "WITHHELD", reason: THREADS_NOT_READ }),
			practice("explains-why", { results: NOT_MET }),
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoPageOverflow();
		await expectTablesScrollInPlace(canvasElement, { expectOverflow: false });
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
