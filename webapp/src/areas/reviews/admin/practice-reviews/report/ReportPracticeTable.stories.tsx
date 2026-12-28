import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { COMPLETE_REPORT, METHOD_CHANGED_REPORT, PARTIAL_REPORT } from "./fixtures";
import { ReportPracticeTable } from "./ReportPracticeTable";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ReportPracticeTable,
	decorators: [withStandardPage],
	args: { practices: COMPLETE_REPORT.practices, progress: "complete" },
	argTypes: { practices: { control: false } },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const [, first] = canvas.getAllByRole("row");
		if (!first) {
			return;
		}
		await expect(within(first).getByText("Errors are handled where they occur")).toBeVisible();
		await expect(within(first).getByText("Done")).toBeVisible();
		await expect(within(first).getByText("Compared")).toBeVisible();
		await expect(within(first).getByText("2 of 3")).toBeVisible();
	},
});

export const MethodChanged = meta.story({
	args: {
		practices: METHOD_CHANGED_REPORT.practices.map((practice, index) =>
			index === 0 ? { ...practice, comparison: "METHOD_CHANGED" as const } : practice,
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Method changed")).toBeVisible();
	},
});

export const WithheldAndIncomplete = meta.story({
	args: {
		practices: PARTIAL_REPORT.practices.map((practice, index) =>
			index === 0
				? {
						...practice,
						status: "WITHHELD" as const,
						reason: "MODEL_UNAVAILABLE",
						listingComplete: false,
					}
				: practice,
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Withheld", { selector: "span" })).toBeVisible();
		await expect(
			canvas.getByText("This practice could not run because no review model was available."),
		).toBeVisible();
		await expect(canvas.getByText(/Listing incomplete/u)).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { practices: [] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "This review reached no practice" }),
		).toBeVisible();
	},
});

export const EmptyAfterTheScanStopped = meta.story({
	args: { practices: [], progress: "stopped" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("It stopped before it reviewed any file against a practice."),
		).toBeVisible();
	},
});
