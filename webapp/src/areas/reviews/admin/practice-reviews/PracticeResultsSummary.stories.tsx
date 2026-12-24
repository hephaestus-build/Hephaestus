import type { StoryContext } from "@storybook/react-vite";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { practiceCounts } from "./fixtures";
import { PracticeResultsSummary } from "./PracticeResultsSummary";

function countsOf(practiceSlug: string) {
	const counts = practiceCounts.find((each) => each.practiceSlug === practiceSlug);
	if (counts === undefined) {
		throw new Error(`The fixtures hold no counts for ${practiceSlug}`);
	}
	return counts;
}

const thinControllers = countsOf("thin-controllers");
const productLanguage = countsOf("product-language");

/**
 * The Observations tab narrowed to one practice: the practice's counts over the chosen days, above its
 * rows. A practice with no result in those days says so instead of showing zeros.
 */
const meta = preview.meta({
	component: PracticeResultsSummary,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		workspaceSlug: "demo",
		practiceSlug: thinControllers.practiceSlug,
		practiceName: thinControllers.practiceName,
		editedIn: "HEPHAESTUS",
		rangeLabel: "Last 30 days",
		counts: { status: "ready", counts: thinControllers, stale: false },
	},
});

function figureOf(canvas: StoryContext["canvas"], label: string) {
	return canvas.getByText(label, { selector: "dt" }).nextElementSibling;
}

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			thinControllers.practiceName,
		);
		await expect(figureOf(canvas, "Observations")).toHaveTextContent("33");
		await expect(figureOf(canvas, "Marked incorrect")).toHaveTextContent("1 of 33");
		await expect(figureOf(canvas, "Feedback delivered")).toHaveTextContent("7 of 10");
		await expect(canvas.getByText("Personal reviews are not counted.")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Edit in Practice setup" })).toBeVisible();
	},
});

/**
 * A practice edited in the practice repository has no editor in Practice setup, so the link opens its
 * read-only level, which says why and offers Edit in Hephaestus.
 */
export const EditedInRepository = meta.story({
	args: { editedIn: "REPOSITORY" },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "Open in Practice setup" });
		// The practice's read-only level, not its editor level (`practice-edit`).
		await expect(link.getAttribute("href")).not.toContain("practice-edit");
		await expect(canvas.queryByRole("link", { name: "Edit in Practice setup" })).toBeNull();
	},
});

/** While the practice list loads, the link opens the practice's level rather than an editor it may not have. */
export const EditedInUnknown = meta.story({
	args: { editedIn: undefined },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "Open in Practice setup" });
		await expect(link.getAttribute("href")).not.toContain("practice-edit");
	},
});

/** A practice whose results composed no feedback says "None", not "0 of 0". */
export const NoFeedback = meta.story({
	args: {
		practiceSlug: productLanguage.practiceSlug,
		practiceName: productLanguage.practiceName,
		counts: { status: "ready", counts: productLanguage, stale: false },
	},
	play: async ({ canvas }) => {
		await expect(figureOf(canvas, "Feedback delivered")).toHaveTextContent("None");
	},
});

export const NoResultsInRange = meta.story({
	args: { counts: { status: "ready", counts: undefined, stale: false } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("No observations to count for this practice in these days."),
		).toBeVisible();
		await expect(canvas.getByText("Personal reviews are not counted.")).toBeVisible();
	},
});

/** The previous range's figures stand in while the new ones load: drained and marked busy. */
export const Stale = meta.story({
	args: { counts: { status: "ready", counts: thinControllers, stale: true } },
	play: async ({ canvas }) => {
		await expect(figureOf(canvas, "Observations")?.closest("dl")).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const Loading = meta.story({
	args: { counts: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			thinControllers.practiceName,
		);
		await expect(canvas.queryByText("Observations", { selector: "dt" })).toBeNull();
	},
});

const retry = fn();
export const LoadFailed = meta.story({
	args: { counts: { status: "error", pending: false, error: { status: 503 }, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load the counts for this practice",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

/** Fewer than five reviews judged the practice: the summary gives no figure. */
export const Withheld = meta.story({
	args: {
		counts: {
			status: "ready",
			stale: false,
			counts: { ...thinControllers, results: null, resultsMarkedIncorrect: null, feedback: null },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Figures for this practice are not shown for this range.");
		await expect(canvas.queryByText("Observations", { selector: "dt" })).toBeNull();
	},
});
