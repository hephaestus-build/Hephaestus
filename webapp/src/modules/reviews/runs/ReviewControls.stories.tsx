import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { questionFormLoader } from "./question-form-loader";
import { ReviewControls } from "./ReviewControls";

const action = () => ({ pending: false, run: fn() });

const meta = preview.meta({
	component: ReviewControls,
	parameters: {
		docs: {
			description: {
				component:
					"What a reader may do to a Hephaestus review: cancel it while it is open, and run it again after it ended. A reader without the right gets no button.",
			},
		},
	},
	args: { state: "running", cancel: action(), repeat: action() },
	render: (args) => (
		<div className="flex flex-wrap items-center gap-2">
			<ReviewControls {...args} />
		</div>
	),
});

/** An open review can be canceled. The reader confirms first. */
export const Running = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Run again" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Cancel review" }));
		await expect(args.cancel.run).not.toHaveBeenCalled();
		// The button that opened the confirmation has the same name, so the press is scoped to it.
		const confirm = within(await screen.findByRole("alertdialog", { name: "Cancel review?" }));
		await userEvent.click(confirm.getByRole("button", { name: "Cancel review" }));
		await expect(args.cancel.run).toHaveBeenCalledOnce();
	},
});

/** A review that failed has nothing to cancel. One press runs it again, and a question is a second choice. */
export const Failed = meta.story({
	loaders: [questionFormLoader],
	args: { state: "failed" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Cancel review" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Run again" }));
		await expect(args.repeat.run).toHaveBeenCalledOnce();
		await expect(args.repeat.run).toHaveBeenLastCalledWith();
		const opener = canvas.getByRole("button", { name: "Run again with a question" });
		await userEvent.click(opener);
		const dialog = within(await screen.findByRole("dialog", { name: "Run again with a question" }));
		const field = dialog.getByRole("textbox", { name: "Question for the new review" });
		await expect(field).toHaveAttribute("maxlength", "4000");
		// The form has no trigger part: it takes focus and gives it back itself.
		await waitFor(async () => expect(field).toHaveFocus());
		await userEvent.type(field, "Is the arrival date tested?");
		await userEvent.click(dialog.getByRole("button", { name: "Run again" }));
		await expect(args.repeat.run).toHaveBeenLastCalledWith("Is the arrival date tested?");
		await waitFor(async () => expect(opener).toHaveFocus());
		// A request that fails leaves the reader on this page, where the form still holds the question.
		await userEvent.click(opener);
		await expect(
			await screen.findByRole("textbox", { name: "Question for the new review" }),
		).toHaveValue("Is the arrival date tested?");
	},
});

/** The server refused the cancel. The review still runs, and the button is there for a new try. */
export const CancelRefused = meta.story({
	args: {
		cancel: { ...action(), failed: "Couldn’t cancel the review." },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Couldn’t cancel the review.");
		await expect(canvas.getByRole("button", { name: "Cancel review" })).toBeEnabled();
	},
});
