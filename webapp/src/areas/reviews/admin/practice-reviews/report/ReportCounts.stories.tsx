import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { COMPLETE_COUNTS, EMPTY_COUNTS, RUNNING_COUNTS } from "./fixtures";
import { ReportCounts } from "./ReportCounts";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ReportCounts,
	decorators: [withStandardPage],
	args: { counts: COMPLETE_COUNTS, recorded: true, progress: "complete", countedNothing: false },
	argTypes: { counts: { control: false } },
});

function figure(canvas: HTMLElement, label: string) {
	return within(canvas).getByText(label, { selector: "dt" }).nextElementSibling;
}

export const Default = meta.story({
	play: async ({ canvasElement, canvas }) => {
		await expect(figure(canvasElement, "Files")).toHaveTextContent("3");
		await expect(figure(canvasElement, "Practice and file pairs")).toHaveTextContent("6");
		await expect(figure(canvasElement, "Reviewed")).toHaveTextContent("3");
		await expect(figure(canvasElement, "Reused")).toHaveTextContent("1");
		await expect(figure(canvasElement, "Problems")).toHaveTextContent("3 2 open");
		await expect(
			canvas.getByText(/Each file can be reviewed against more than one practice\./u),
		).toBeVisible();
		await expect(canvas.getByText(/As recorded when the review ended\./u)).toBeVisible();
	},
});

export const TotalsNotKnownYet = meta.story({
	args: { counts: RUNNING_COUNTS, recorded: false, progress: "active" },
	play: async ({ canvasElement, canvas }) => {
		await expect(figure(canvasElement, "Files")).toHaveTextContent("Not known yet");
		await expect(figure(canvasElement, "Practice and file pairs")).toHaveTextContent(
			"Not known yet",
		);
		await expect(canvas.queryByText(/%/u)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/As recorded/u)).not.toBeInTheDocument();
	},
});

/** A failed review that never listed the repository: no zero may read as a clean result. */
export const StoppedBeforeCounting = meta.story({
	args: { counts: EMPTY_COUNTS, recorded: true, progress: "stopped", countedNothing: true },
	play: async ({ canvasElement, canvas }) => {
		await expect(figure(canvasElement, "Files")).toHaveTextContent(/^Not known$/u);
		await expect(figure(canvasElement, "Reviewed")).toHaveTextContent("—Not counted");
		await expect(figure(canvasElement, "Problems")).toHaveTextContent("—Not counted");
		await expect(canvas.queryByText("0")).not.toBeInTheDocument();
		await expect(
			canvas.getByText("The review stopped before it reviewed any file, so it has no counts."),
		).toBeVisible();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const Embedded = meta.story({
	args: {
		compact: true,
		counts: { ...EMPTY_COUNTS, files: 1, practiceItemPairs: 1, reviewed: 1, met: 1 },
	},
	play: async ({ canvasElement, canvas }) => {
		await expect(figure(canvasElement, "Practice checks")).toHaveTextContent("1");
		await expect(canvas.queryByText("Problems")).not.toBeInTheDocument();
	},
});
