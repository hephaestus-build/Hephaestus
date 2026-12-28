import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { finished, savedCase } from "./calibration-fixtures";
import { PracticeTestMatrix } from "./WorkspaceCalibrationLevel";

const reports = [true, false, false, true, true, false].map((baselineMet, index) => {
	const changed = index === 1 || index === 3;
	const existing = finished(2, baselineMet);
	const candidate = finished(3, changed ? !baselineMet : baselineMet);
	return {
		saved: { ...savedCase, caseRef: `case-${index}`, itemId: String(51 + index) },
		tests: [
			{ ...existing, reviewId: `earlier-${index}` },
			{ ...candidate, reviewId: `later-${index}` },
		],
	};
});

const meta = preview.meta({
	component: PracticeTestMatrix,
	parameters: { layout: "padded" },
	args: { reports, onRead: fn() },
});

export const SixSavedCases = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		const rows = canvas.getAllByRole("row");
		await expect(rows).toHaveLength(7);
		await expect(rows[1]).toHaveTextContent("Work 52");
		await expect(rows[2]).toHaveTextContent("Work 54");
		await userEvent.click(
			canvas.getByRole("button", { name: /read result for version 3.*work 54/iu }),
		);
		await expect(args.onRead).toHaveBeenLastCalledWith("later-3");
	},
});

export const Phone = meta.story({ globals: { viewport: { value: "phone390" } } });
