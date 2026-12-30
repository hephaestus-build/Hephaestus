import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ReviewFindings } from "./ReviewFindings";

const check = {
	target: "test",
	practiceId: 1,
	practiceVersionId: 2,
	run: "run",
	practiceName: "Test retry limits",
	state: "result",
	resultId: "a",
	verdict: "NOT_MET",
};
const meta = preview.meta({
	component: ReviewFindings,
	args: {
		stopping: false,
		onOpen: fn(),
		answer: (id) => (
			<p>
				{id === "a"
					? "The test never reaches the retry limit."
					: "The change explains the retry limit."}
			</p>
		),
		visible: [check],
	},
});
export const Findings = meta.story({
	args: {
		visible: [
			check,
			{
				...check,
				target: "description",
				practiceName: "Explain the change",
				verdict: "MET",
				resultId: "b",
			},
			{
				...check,
				target: "gap",
				practiceName: "Check upgrades",
				state: "partial",
				verdict: undefined,
				resultId: undefined,
				reason: "INCOMPLETE",
			},
		],
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("The test never reaches the retry limit.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Met · 1" }));
		await expect(canvas.getByText("The change explains the retry limit.")).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: /How this was checked · Test retry limits/u }),
		);
		await expect(args.onOpen).toHaveBeenCalledWith(check);
	},
});
export const Empty = meta.story({ args: { visible: [] } });
export const Running = meta.story({
	args: { visible: [{ ...check, state: "open", resultId: undefined, verdict: undefined }] },
});
export const Stopping = meta.story({ args: { ...Running.input.args, stopping: true } });
