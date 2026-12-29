import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Navigation } from "@/stories/navigation/Navigation";

const meta = preview.meta({
	component: Navigation,
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("heading", { name: "Practice setup", level: 1 })).toBeVisible();
		// Leave the starting screen in place for readers who want to walk the path themselves.
		if (import.meta.env.MODE !== "test") {
			return;
		}

		for (const name of [
			"Open version 4",
			args.integrated === true ? "Open tests" : "Open Calibration",
			"Compare v3 and v4",
			"Start tests",
			"Next change",
			"Choose practices to activate",
		]) {
			await userEvent.click(canvas.getByRole("button", { name }));
		}
		await userEvent.click(canvas.getByRole("button", { name: "Back to Comparison" }));
		await userEvent.click(
			await canvas.findByRole("button", { name: "Choose practices to activate" }),
		);
		await expect(canvas.getAllByRole("checkbox", { checked: true })).toHaveLength(2);
		await expect(canvas.getAllByRole("checkbox", { checked: false })).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "Activate v4 for 2" }));
		await userEvent.click(canvas.getByRole("button", { name: "View agent runs" }));
		await userEvent.click(canvas.getByRole("link", { name: /Review · PR 48/u }));
		await expect(canvas.getByText("Explain the change, Name the risk")).toBeVisible();
	},
	parameters: {
		layout: "fullscreen",
		docs: { story: { inline: false, height: "900px" } },
		chromatic: { viewports: [390, 1440] },
	},
});

/** Main has the shell and practice setup. PR #8260 has version files and comparison results. The three separate administration entries are proposed. Open version 4, test it, and select two practices. */
export const ThreeEntries = meta.story({
	args: { start: "Practice setup" },
});

/** Main has the shell and practice setup. PR #8260 has saved cases and comparisons. In this proposal, save work from a review or a URL. Workflows → Saved cases holds copies, notes, expiry and deletion. Open a case to plan a test. A workflow has Definition, Versions, Tests and Used by. Tests shows the plan, scope, model, expected answers, comparisons, evidence, steps and costs. Agent runs shows attempts and links to cancellation or retry. Practice setup controls activation. */
export const TwoEntries = meta.story({
	args: { start: "Practice setup", integrated: true },
});
