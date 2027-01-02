import { expect, fn, screen, userEvent, waitFor } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { renderDialog } from "@/stories/DialogExample";
import { expectSettledVisible } from "@/stories/overlay";

import { entryByKey, managedEntries } from "./learning-fixtures";
import { MaterialCompetenciesDialog } from "./MaterialCompetenciesDialog";

const competencies = managedEntries.filter(({ kind }) => kind === "COMPETENCY");
const title = "Competencies of Keep functions small and single-purpose";

const meta = preview.meta({
	component: MaterialCompetenciesDialog,
	render: renderDialog(MaterialCompetenciesDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		material: entryByKey("keep-functions-small"),
		competencies,
		open: true,
		pending: false,
		onOpenChange: fn(),
		onSubmit: fn(async () => true),
	},
	argTypes: { material: { control: false }, competencies: { control: false } },
});

/** The competencies of the practice are checked. A competency that members do not see says so. */
export const Default = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByRole("heading", { name: title }));
		await expect(
			screen.getByRole("checkbox", { name: "Limiting work to one thing" }),
		).toBeChecked();
		await expect(screen.getByRole("checkbox", { name: "Writing maintainable code" })).toBeChecked();
		await expect(screen.getByRole("checkbox", { name: "Testing your changes" })).not.toBeChecked();
		await expect(screen.getByText("Archived")).toBeVisible();
		await expect(screen.getByText("Not published")).toBeVisible();
	},
});

/** With no competency, the practice stands under Other. The server gets what the admin saw and the new choice. */
export const ChooseNone = meta.story({
	play: async ({ args }) => {
		await userEvent.click(
			await screen.findByRole("checkbox", { name: "Limiting work to one thing" }),
		);
		await userEvent.click(screen.getByRole("checkbox", { name: "Writing maintainable code" }));
		await userEvent.click(screen.getByRole("button", { name: "Save" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(
			expect.objectContaining({ key: "keep-functions-small" }),
			{ from: ["limiting-work-to-one-thing", "writing-maintainable-code"], to: [] },
		);
		await waitFor(async () => expect(args.onOpenChange).toHaveBeenCalledWith(false));
	},
});

/** Nothing changed, so Save closes the dialog and sends nothing. */
export const SaveWithoutAChange = meta.story({
	play: async ({ args }) => {
		await userEvent.click(await screen.findByRole("button", { name: "Save" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
		await expect(args.onSubmit).not.toHaveBeenCalled();
	},
});

/** The server refused the change, and the host said why. The dialog stays open with the choice. */
export const SaveRefused = meta.story({
	args: { onSubmit: fn(async () => false) },
	play: async ({ args }) => {
		const added = await screen.findByRole("checkbox", { name: "Testing your changes" });
		await userEvent.click(added);
		await userEvent.click(screen.getByRole("button", { name: "Save" }));
		await waitFor(async () => expect(args.onSubmit).toHaveBeenCalledTimes(1));
		await expect(args.onOpenChange).not.toHaveBeenCalled();
		await expect(added).toBeChecked();
	},
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ args }) => {
		await expect(await screen.findByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		const box = screen.getByRole("checkbox", { name: "Limiting work to one thing" });
		await expect(box).toBeDisabled();
		// A refusal needs the choice, so the dialog stays until the answer.
		await expect(screen.queryByRole("button", { name: "Close" })).toBeNull();
		await userEvent.keyboard("{Escape}");
		await expect(box).toBeVisible();
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** Long names wrap in the title and beside each box. */
export const LongNames = meta.story({
	args: {
		material: { ...entryByKey("keep-functions-small"), name: longName },
		competencies: competencies.map((competency) => ({
			...competency,
			name: `${competency.name}: ${longName}`,
		})),
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectSettledVisible(
			await screen.findByRole("heading", { name: `Competencies of ${longName}` }),
		);
	},
});
