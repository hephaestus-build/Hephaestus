import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	AskTeamQuestionFormLoadError,
	AskTeamQuestionFormSkeleton,
	LazyAskTeamQuestionForm,
} from "./LazyAskTeamQuestionForm";

const meta = preview.meta({
	component: LazyAskTeamQuestionForm,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { text: "", onTextChange: fn(), onAsk: fn() },
	decorators: [
		(Story) => (
			<div className="max-w-xl">
				<Story />
			</div>
		),
	],
});

/** The form loads from its own code on first use and then reads as the form itself. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("form", { name: "Ask Hephaestus" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Ask" })).toBeEnabled();
	},
});

/** While the code loads, a skeleton in the form's shape holds its place, so the discussion does not jump. */
export const Loading = meta.story({
	render: () => <AskTeamQuestionFormSkeleton />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Loading the question form" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByRole("button", { name: "Ask" })).toBeNull();
	},
});

/** A failed Ask shows its message inside the loaded form, as the form itself does, and the text stays. */
export const AskError = meta.story({
	args: { text: "Why did the lane fail?", error: { kind: "FAILED" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			"We could not confirm that your question was posted. Try again.",
		);
		await expect(canvas.getByRole("textbox", { name: "Your question" })).toHaveValue(
			"Why did the lane fail?",
		);
	},
});

/** When the form's code cannot load, its place says so and asks for a reload, because a retry cannot help. */
export const LoadError = meta.story({
	render: () => <AskTeamQuestionFormLoadError />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"The question form could not load. Reload the page and try again.",
		);
		await expect(canvas.queryByRole("textbox", { name: "Your question" })).toBeNull();
	},
});
