import { useState } from "react";
import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectReachableControls } from "@/stories/reflow";

import { Button } from "@/components/ui/button";

import { RecordTeamDecisionForm, type RecordTeamDecisionFormProps } from "./RecordTeamDecisionForm";

const TEMPLATE = "Try:\nWhy:\nLook for in the next version:";

const meta = preview.meta({
	component: RecordTeamDecisionForm,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		problemSummary:
			"The map assumes a step-free route to the return point, with no evidence for it.",
		teamName: "Wayfinding",
		onRecord: fn(),
	},
	decorators: [
		(Story) => (
			<div className="max-w-xl">
				<Story />
			</div>
		),
	],
});

/** No prompt and no template: a state, an empty note, and who will see the record. */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("radio", { name: /^Open/u })).toBeChecked();
		await expect(canvas.getByRole("textbox", { name: "Note" })).not.toHaveAttribute("placeholder");
		await expect(canvas.queryByRole("button", { name: "Use the template" })).toBeNull();
		await expect(canvas.getByText(/sees this record and your name on it/u)).toHaveTextContent(
			"Every current member of Team Wayfinding sees this record and your name on it.",
		);
		await expect(args.onRecord).not.toHaveBeenCalled();
		// ADR 0170: Record writes, so page tools stop at it and only the member presses it.
		await expect(canvas.getByRole("button", { name: "Record" })).toHaveAttribute(
			"data-agent-confirm",
			"Records this decision with your note. Every current member of the team sees it and your name.",
		);
	},
});

/**
 * The answer left a real choice: the note starts empty, with the prompt as its placeholder and the template one press
 * away. Hephaestus wrote no note text.
 */
export const EmptyNoteWithPrompt = meta.story({
	args: { prompt: true },
	play: async ({ canvas }) => {
		const note = canvas.getByRole("textbox", { name: "Note" });
		await expect(note).toHaveAttribute(
			"placeholder",
			"What will you try, why, and what would you look for in the next version?",
		);
		await expect(note).toHaveValue("");
		await expect(canvas.getByRole("button", { name: "Use the template" })).toBeVisible();
	},
});

/** "Use the template" fills the empty note, the member writes in it, and only Record writes. */
export const TemplateUsedThenFilled = meta.story({
	args: { prompt: true },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Use the template" }));
		const note = canvas.getByRole("textbox", { name: "Note" });
		await expect(note).toHaveValue(TEMPLATE);
		await expect(args.onRecord).not.toHaveBeenCalled();
		await userEvent.type(note, " the documented route.");
		await userEvent.click(canvas.getByRole("radio", { name: /^Acted on/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(args.onRecord).toHaveBeenCalledWith({
			state: "ACTED_ON",
			note: `${TEMPLATE} the documented route.`,
		});
	},
});

const OWN = "We disagree: the route is documented in our appendix.";

/**
 * The order rule for the template (review of #5471): whatever the order of typing and pressing, the member's own words
 * stay. Only their typing removes a character.
 */
export const OwnWordsThenTemplate = meta.story({
	args: { prompt: true },
	play: async ({ args, canvas }) => {
		const note = canvas.getByRole("textbox", { name: "Note" });
		await userEvent.type(note, OWN);
		await userEvent.click(canvas.getByRole("button", { name: "Use the template" }));
		await expect(note).toHaveValue(`${OWN}\n\n${TEMPLATE}`);
		await userEvent.click(canvas.getByRole("button", { name: "Use the template" }));
		await expect(note).toHaveValue(`${OWN}\n\n${TEMPLATE}\n\n${TEMPLATE}`);
		await expect(args.onRecord).not.toHaveBeenCalled();
	},
});

/** The form, with a control that changes the current record after it opened, as a refetch would. */
function NewerRecordArrives(args: RecordTeamDecisionFormProps) {
	const [seen, setSeen] = useState(args.currentRecordId);
	return (
		<>
			<Button
				size="sm"
				variant="outline"
				onClick={() => setSeen("d1000000-0000-4000-8000-000000000099")}
			>
				A newer record arrives
			</Button>
			<RecordTeamDecisionForm {...args} currentRecordId={seen} />
		</>
	);
}

/** The record the member saw is fixed when the form opens; a record that arrives later is not taken over silently. */
export const SupersedesTheRecordSeenAtOpening = meta.story({
	args: { currentRecordId: "d1000000-0000-4000-8000-000000000001" },
	render: (args) => <NewerRecordArrives {...args} />,
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "A newer record arrives" }));
		await userEvent.type(canvas.getByRole("textbox", { name: "Note" }), "Still open.");
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(args.onRecord).toHaveBeenCalledWith({
			state: "OPEN",
			note: "Still open.",
			supersedesId: "d1000000-0000-4000-8000-000000000001",
		});
	},
});

/** Recording names the record the member saw, so a newer one makes the server refuse instead of overwrite. */
export const RecordsAgainstTheSeenRecord = meta.story({
	args: { currentState: "OPEN", currentRecordId: "d1000000-0000-4000-8000-000000000001" },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: /^Acted on/u }));
		await userEvent.type(canvas.getByRole("textbox", { name: "Note" }), "We walked the route.");
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(args.onRecord).toHaveBeenCalledWith({
			state: "ACTED_ON",
			note: "We walked the route.",
			supersedesId: "d1000000-0000-4000-8000-000000000001",
		});
	},
});

/** A team declines: Dismissed, with its reason in the note. */
export const Declined = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: /^Dismissed/u }));
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Note" }),
			"Out of scope for this course.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(args.onRecord).toHaveBeenCalledWith({
			state: "DISMISSED",
			note: "Out of scope for this course.",
		});
	},
});

/** Every state needs a note, Dismissed too: an empty or blank note records nothing and says what is missing. */
export const NoteRequired = meta.story({
	play: async ({ args, canvas }) => {
		const note = canvas.getByRole("textbox", { name: "Note" });
		await userEvent.click(canvas.getByRole("radio", { name: /^Dismissed/u }));
		await userEvent.type(note, "   ");
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(args.onRecord).not.toHaveBeenCalled();
		await expect(note).toHaveAttribute("aria-invalid", "true");
		await expect(note).toHaveAccessibleDescription("Write a note: what the team decided and why.");
	},
});

/** The template's headings alone are not a note: a decision note is in the member's own words. */
export const TemplateOnlyRefused = meta.story({
	args: { prompt: true },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Use the template" }));
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(args.onRecord).not.toHaveBeenCalled();
		const note = canvas.getByRole("textbox", { name: "Note" });
		await expect(note).toHaveAttribute("aria-invalid", "true");
		await expect(note).toHaveAccessibleDescription("Write a note: what the team decided and why.");
	},
});

/**
 * The server's 2,000-character limit is checked on Record, after the template too. The field never cuts a paste short:
 * only the member's own typing removes a character.
 */
export const NoteTooLong = meta.story({
	args: { prompt: true },
	play: async ({ args, canvas }) => {
		const note = canvas.getByRole("textbox", { name: "Note" });
		await userEvent.click(note);
		await userEvent.paste("a".repeat(1990));
		await userEvent.click(canvas.getByRole("button", { name: "Use the template" }));
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(args.onRecord).not.toHaveBeenCalled();
		await expect(note).toHaveAttribute("aria-invalid", "true");
		await expect(note).toHaveAccessibleDescription("2,031 of 2,000 characters. Shorten the note.");
	},
});

/** The limit is 2,000 characters, so a note of exactly 2,000 records. The count is of the text that Record sends. */
export const NoteAtTheLimit = meta.story({
	play: async ({ args, canvas }) => {
		const note = canvas.getByRole("textbox", { name: "Note" });
		const text = "a".repeat(2000);
		await userEvent.click(note);
		await userEvent.paste(text);
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(note).not.toHaveAttribute("aria-invalid", "true");
		await expect(args.onRecord).toHaveBeenCalledWith({ state: "OPEN", note: text });
	},
});

/** A form that opens with the words of a refused Record, so the member keeps what they wrote. */
export const OpensWithKeptNote = meta.story({
	args: { initialNote: "We walked the route.", currentState: "ACTED_ON" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Note" })).toHaveValue("We walked the route.");
		await expect(canvas.getByRole("radio", { name: /^Acted on/u })).toBeChecked();
	},
});

/** Recording: the button says so at once. */
export const Recording = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Recording…" })).toBeVisible();
	},
});

/** The decision changed since the form opened: nothing was overwritten, and the form says what to do. */
export const SupersededError = meta.story({
	args: { recordError: "SUPERSEDED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The decision changed; reload it.")).toBeVisible();
	},
});

/** Another change was in progress: nothing was recorded, the note stays, and the same Record can succeed now. */
export const BusyError = meta.story({
	args: { recordError: "BUSY" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Another change is in progress. Try again.")).toBeVisible();
	},
});

/** The problem went before the member recorded, with its version or its practice: nothing can be recorded on it. */
export const UnavailableError = meta.story({
	args: { recordError: "UNAVAILABLE" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"This problem is no longer available, so a decision cannot be recorded on it.",
			),
		).toBeVisible();
	},
});

export const FailedError = meta.story({
	args: { recordError: "FAILED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your decision was not recorded. Try again.")).toBeVisible();
	},
});

export const Reflow = meta.story({
	...EmptyNoteWithPrompt.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const radios = canvas.getAllByRole("radio", { name: /^(?:Open|Acted on|Dismissed)/u });
		const labels = radios.map((radio) => {
			const label = radio.closest("label");
			if (label === null) {
				throw new Error("The radio's label is its touch target.");
			}
			return label;
		});
		await expectReachableControls([
			...labels,
			canvas.getByRole("textbox", { name: "Note" }),
			canvas.getByRole("button", { name: "Use the template" }),
			canvas.getByRole("button", { name: "Record" }),
		]);
	},
});
