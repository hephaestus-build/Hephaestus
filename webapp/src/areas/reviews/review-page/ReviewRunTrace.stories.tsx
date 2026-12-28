import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { minutesBefore, secondsAfter } from "@/stories/story-clock";
import { ReviewRunTrace } from "./ReviewRunTrace";

const start = minutesBefore(5);
const meta = preview.meta({
	component: ReviewRunTrace,
	args: {
		cost: "$0.04",
		elapsed: "35 s",
		phases: [
			{
				id: "find",
				label: "Find evidence",
				entries: [
					{
						id: "verify",
						label: "Find verification steps",
						state: "SUCCEEDED",
						model: "Quick",
						inputTokens: 812,
						outputTokens: 123,
						startedAt: start,
						endedAt: secondsAfter(start, 14),
						detail: <p>The pull request has a reproduction step and no expected output.</p>,
					},
				],
			},
			{
				id: "check",
				label: "Check results",
				entries: [
					{
						id: "check-quote",
						label: "Check quoted evidence",
						state: "FAILED",
						model: "Strong",
						startedAt: secondsAfter(start, 14),
						endedAt: secondsAfter(start, 35),
						detail: <p>The cited passage was unavailable.</p>,
					},
				],
			},
		],
	},
	parameters: { chromatic: { viewports: [320, 390, 1440] } },
});
export const Trace = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Inspect Check quoted evidence" }));
		await expect(canvas.getByText("The cited passage was unavailable.")).toBeVisible();
	},
});
export const Waiting = meta.story({
	args: {
		cost: undefined,
		elapsed: undefined,
		phases: [{ id: "find", label: "Find evidence", entries: [] }],
	},
});
export const NoTraceKept = meta.story({ args: { phases: [] } });
