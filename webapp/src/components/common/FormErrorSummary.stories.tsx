import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

import { FormErrorSummary } from "./FormErrorSummary";

const meta = preview.meta({
	component: FormErrorSummary,
	parameters: { layout: "padded" },
	args: {
		errors: [
			{
				fieldId: "practice-name",
				message: "Enter a name of at least 3 characters.",
			},
			{ fieldId: "practice-criteria", message: "Say what this practice checks." },
		],
	},
	decorators: [
		(Story) => (
			<div className="space-y-6">
				<Story />
				<div className="space-y-2">
					<Label htmlFor="practice-name">Name</Label>
					<Input id="practice-name" />
					<Label htmlFor="practice-criteria">What to look for</Label>
					<Input id="practice-criteria" />
				</div>
			</div>
		),
	],
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// A live region, so the refusal is announced without competing for focus with the field the
		// form sends the reader to.
		canvas.getByRole("alert");
		canvas.getByRole("heading", { name: "There are 2 problems" });
	},
});

export const EntryMovesFocusToItsField = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("link", { name: /Enter a name of at least 3 characters/u }),
		);
		// A frame later: an entry may first have to reveal a collapsed section for its field to exist.
		await waitFor(async () => expect(canvas.getByLabelText("Name")).toHaveFocus());
	},
});

const collapsedSlugError = {
	fieldId: "hidden-field",
	message: "Enter an identifier of 3–64 lowercase letters, numbers and single hyphens.",
	reveal: fn(),
};

export const EntryRevealsACollapsedSectionFirst = meta.story({
	args: { errors: [collapsedSlugError] },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("link", { name: /identifier/u }));
		await expect(collapsedSlugError.reveal).toHaveBeenCalledOnce();
	},
});

export const SingleProblem = meta.story({
	args: { errors: [{ fieldId: "practice-name", message: "Enter a name." }] },
	play: async ({ canvas }) => {
		canvas.getByRole("heading", { name: "There is a problem" });
	},
});

export const NoProblems = meta.story({
	args: { errors: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
