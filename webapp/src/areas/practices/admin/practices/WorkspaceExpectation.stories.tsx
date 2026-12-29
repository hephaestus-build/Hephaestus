import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { Stateful } from "@/stories/stateful";
import { WorkspaceExpectation } from "./WorkspaceExpectation";

const meta = preview.meta({
	component: WorkspaceExpectation,
	tags: ["autodocs"],
	args: { name: "Describe the test", disabled: false, answer: { reason: "" }, onChange: fn() },
	render: (args) => (
		<Stateful initial={args.answer}>
			{(answer, change) => (
				<WorkspaceExpectation
					{...args}
					answer={answer}
					onChange={(next) => {
						change(next);
						args.onChange(next);
					}}
				/>
			)}
		</Stateful>
	),
});
export const Empty = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Reason for Describe the test" }),
			"This adds a rule.",
		);
		await userEvent.click(canvas.getByRole("radio", { name: "No" }));
		await expect(args.onChange).toHaveBeenLastCalledWith({
			expectation: "NEW",
			reason: "This adds a rule.",
		});
	},
});
export const Invalid = meta.story({ args: { answer: { expectation: "NEW", reason: "  " } } });
export const Saving = meta.story({
	args: { disabled: true, answer: { expectation: "SAME", reason: "The wording is clearer." } },
});
