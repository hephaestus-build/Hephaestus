import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";

import { type PlannedPractice, PlannedPracticeList } from "./PlannedPracticeList";

const NO_CHECKS = { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 };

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
		checks: NO_CHECKS,
		reason: null,
		...values,
	};
}

const MET = { ...NO_CHECKS, met: 1 };
const NOT_MET = { ...NO_CHECKS, notMet: 1 };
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
				checks: NOT_MET,
			}),
			practice("tests-new-behavior", {
				checks: MET,
			}),
			practice("one-change", { checks: MET }),
			practice("no-secrets", {
				checks: { ...NO_CHECKS, doesNotApply: 1 },
			}),
		],
	},
});

export default meta;

/** The reason that all practices of a group share stands once. */
export const MostlyWithheld = meta.story({
	args: {
		practices: [
			practice("explains-why", { checks: NOT_MET }),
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

/**
 * A practice that somebody has to act on stands apart from the ones that were withheld on purpose, and
 * before them. Its heading says so in words, and only it is amber.
 */
export const WithheldUntilSomebodyActs = meta.story({
	args: {
		practices: [
			practice("links-the-issue", {
				status: "WITHHELD",
				reason:
					"Not reviewed: reviews were turned off before the review reached this practice. It says nothing about the work.",
			}),
			practice("clear-errors", {
				status: "WITHHELD",
				needsAction: true,
				reason:
					"Hephaestus cannot use this practice’s Review on or About settings for this kind of work. Ask a workspace admin to check them.",
			}),
			practice("one-change", { checks: MET }),
		],
	},
	play: async ({ canvas }) => {
		const headings = canvas
			.getAllByRole("rowheader")
			.map((heading) => heading.textContent)
			.filter((text) => text.startsWith("Withheld"));
		await expect(headings).toHaveLength(2);
		await expect(headings[0]).toMatch(/^Withheld, needs action \(1\)/u);
		await expect(headings[1]).toMatch(/^Withheld \(1\)/u);
		const act = groupOf(canvas.getByRole("rowheader", { name: /^Withheld, needs action \(1\)/u }));
		await expect(act.getByText(/Ask a workspace admin to check them\./u)).toBeVisible();
		await expect(act.queryByText(/reviews were turned off/u)).not.toBeInTheDocument();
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
			practice("one-change", { checks: MET }),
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
				checks: NOT_MET,
				reason: "An earlier review of the same version made this check.",
			}),
			practice("one-change", { checks: MET }),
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
				checks: null,
			}),
			practice("no-secrets", { status: "QUEUED", checks: null }),
		],
	},
	play: async ({ canvas }) => {
		const ended = canvas.getByRole("row", { name: /Explains why the change is needed/u });
		await expect(within(ended).getByText("Private")).toBeVisible();
		await expect(canvas.getAllByText("Private")).toHaveLength(1);
		await expect(canvas.queryByText("No check")).toBeNull();
		await expect(canvas.getByText(/Checks from personal reviews stay private\./u)).toBeVisible();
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

/** When a practice read several files, its row counts the checks of each outcome. */
export const SeveralFiles = meta.story({
	args: {
		practices: [
			practice("clear-errors", {
				checks: { met: 14, notMet: 3, doesNotApply: 0, couldNotDetermine: 1 },
			}),
			practice("no-secrets", { reason: "The check had no proof in the work." }),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("3 not met")).toBeVisible();
		await expect(canvas.getByText("The check had no proof in the work.")).toBeVisible();
		await expect(canvas.queryByText("No check")).toBeNull();
	},
});

/** A practice opens from its name, its checks from their outcome, and its problems from their own link. */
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
			practice("explains-why", { checks: NOT_MET }),
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoPageOverflow();
		await expectTablesScrollInPlace(canvasElement, { expectOverflow: false });
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
