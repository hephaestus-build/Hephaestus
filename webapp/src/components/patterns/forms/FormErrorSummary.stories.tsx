import { useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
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
	render: ({ errors, ...args }, { id }) => (
		<div className="space-y-6">
			<FormErrorSummary
				{...args}
				errors={errors.map((error) => ({ ...error, fieldId: `${id}-${error.fieldId}` }))}
			/>
			<div className="space-y-2">
				<Label htmlFor={`${id}-practice-name`}>Name</Label>
				<Input id={`${id}-practice-name`} />
				<Label htmlFor={`${id}-practice-criteria`}>What to look for</Label>
				<Input id={`${id}-practice-criteria`} />
			</div>
		</div>
	),
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const entries = window.history.length;
		// A live region, so the refusal is announced without competing for focus with the field the
		// form sends the reader to.
		canvas.getByRole("alert");
		canvas.getByRole("heading", { name: "There are 2 problems" });
		await userEvent.click(
			canvas.getByRole("link", { name: /Enter a name of at least 3 characters/u }),
		);
		await expect(canvas.getByLabelText("Name")).toHaveFocus();
		// Back still leaves the form.
		await expect(window.history.length).toBe(entries);
	},
});

function CollapsedSection() {
	const [open, setOpen] = useState(false);
	return (
		<>
			<FormErrorSummary
				errors={[
					{
						fieldId: "hidden-field",
						message: "Choose a different identifier.",
						reveal: () => setOpen(true),
					},
				]}
			/>
			<Collapsible open={open} onOpenChange={setOpen}>
				<CollapsibleTrigger>Technical settings</CollapsibleTrigger>
				<CollapsibleContent>
					<Label htmlFor="hidden-field">Identifier</Label>
					<Input id="hidden-field" />
				</CollapsibleContent>
			</Collapsible>
		</>
	);
}

export const EntryRevealsACollapsedSectionFirst = meta.story({
	render: () => <CollapsedSection />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByLabelText("Identifier")).toBeNull();
		await userEvent.click(canvas.getByRole("link", { name: /identifier/u }));
		await expect(canvas.getByLabelText("Identifier")).toHaveFocus();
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
