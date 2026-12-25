import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectReachableControls } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";

import { RecordTeamDecisionForm } from "./RecordTeamDecisionForm";

const TEMPLATE = "Try:\nWhy:\nLook for in the next version:";
const SEEN = { id: "d1000000-0000-4000-8000-000000000001", decidedAt: daysBefore(2) };

const meta = preview.meta({
	component: RecordTeamDecisionForm,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		problemSummary:
			"The map assumes a step-free route to the return point, with no evidence for it.",
		teamName: "Wayfinding",
		draft: { state: "OPEN", note: "" },
		onDraftChange: fn(),
		onRecord: fn(),
	},
	// The page holds the draft. The story holds it here and still reports each change to the spy.
	render: (args) => (
		<Stateful initial={args.draft}>
			{(draft, setDraft) => (
				<RecordTeamDecisionForm
					{...args}
					draft={draft}
					onDraftChange={(next) => {
						args.onDraftChange(next);
						setDraft(next);
					}}
				/>
			)}
		</Stateful>
	),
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
		await expect(canvas.getByText("First decision for this problem")).toBeVisible();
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
		await userEvent.click(note);
		await userEvent.paste(" the documented route.");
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

/** A decision that the page shows: the form says what it replaces, and Record names it. */
export const ReplacesTheShownDecision = meta.story({
	args: { replaces: SEEN, draft: { state: "OPEN", note: "" } },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText(/^Replaces the decision from /u)).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: /^Acted on/u }));
		await userEvent.click(canvas.getByRole("textbox", { name: "Note" }));
		await userEvent.paste("We walked the route.");
		await userEvent.click(canvas.getByRole("button", { name: "Record" }));
		await expect(args.onRecord).toHaveBeenCalledWith({
			state: "ACTED_ON",
			note: "We walked the route.",
			supersedesId: SEEN.id,
		});
	},
});

/** A team declines: Dismissed, with its reason in the note. */
export const Declined = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: /^Dismissed/u }));
		await userEvent.click(canvas.getByRole("textbox", { name: "Note" }));
		await userEvent.paste("Out of scope for this course.");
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

/**
 * A note that shows nothing records nothing, as on the server: variation selectors, the combining grapheme joiner, a
 * zero-width space and the Braille blank.
 */
export const InvisibleNoteRefused = meta.story({
	play: async ({ args, canvas }) => {
		const note = canvas.getByRole("textbox", { name: "Note" });
		for (const invisible of [
			"\u180B",
			"\u180C",
			"\u180D",
			"\u180F",
			"\u034F",
			"\uFE0F",
			"\u200B",
			"\u2800",
		]) {
			await userEvent.clear(note);
			await userEvent.click(note);
			await userEvent.paste(invisible);
			await userEvent.click(canvas.getByRole("button", { name: "Record" }));
			await expect(note).toHaveAttribute("aria-invalid", "true");
		}
		await expect(args.onRecord).not.toHaveBeenCalled();
		await expect(note).toHaveAccessibleDescription("Write a note: what the team decided and why.");
	},
});

/** A visible character beside an ignorable one is a note, and Record sends it exactly as typed. */
export const VisibleWithIgnorableRecorded = meta.story({
	play: async ({ args, canvas }) => {
		const note = canvas.getByRole("textbox", { name: "Note" });
		for (const visible of ["\u2764\uFE0F", "\u{1F44D}\u200D ok", "\u{1F469}\u200D\u{1F4BB}"]) {
			await userEvent.clear(note);
			await userEvent.click(note);
			await userEvent.paste(visible);
			await userEvent.click(canvas.getByRole("button", { name: "Record" }));
			await expect(args.onRecord).toHaveBeenLastCalledWith({ state: "OPEN", note: visible });
		}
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

/** A form that shows the draft that the page holds, so the member keeps what they wrote. */
export const ShowsTheHeldDraft = meta.story({
	args: { draft: { state: "ACTED_ON", note: "We walked the route." } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Note" })).toHaveValue("We walked the route.");
		await expect(canvas.getByRole("radio", { name: /^Acted on/u })).toBeChecked();
	},
});

/**
 * Recording: the button says so at once, and the note and the state hold still. A change after the press would be lost
 * when the record succeeds and the form closes.
 */
export const Recording = meta.story({
	args: { pending: true, prompt: true, draft: { state: "ACTED_ON", note: "We walked the route." } },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("button", { name: "Recording…" })).toBeVisible();
		const note = canvas.getByRole("textbox", { name: "Note" });
		await expect(note).toHaveAttribute("readonly");
		await userEvent.type(note, " More.");
		await expect(note).toHaveValue("We walked the route.");
		await userEvent.click(canvas.getByRole("radio", { name: /^Dismissed/u }));
		await expect(canvas.getByRole("radio", { name: /^Acted on/u })).toBeChecked();
		await expect(canvas.getByRole("button", { name: "Use the template" })).toBeDisabled();
		await expect(args.onDraftChange).not.toHaveBeenCalled();
	},
});

/**
 * Another Record is in flight: the page records one decision at a time. The button says why it waits, and the fields
 * hold still.
 */
export const WaitsForAnotherRecord = meta.story({
	args: { hold: "ANOTHER_RECORD", draft: { state: "OPEN", note: "We walked the route." } },
	play: async ({ args, canvas }) => {
		const record = canvas.getByRole("button", { name: "Record" });
		await expect(record).toHaveAttribute("aria-disabled", "true");
		await expect(record).toHaveAccessibleDescription(
			"Another decision is being recorded. Record this one when that is done.",
		);
		await userEvent.click(record);
		await expect(args.onRecord).not.toHaveBeenCalled();
		const note = canvas.getByRole("textbox", { name: "Note" });
		await expect(note).toHaveAttribute("readonly");
		await userEvent.type(note, " More.");
		await expect(note).toHaveValue("We walked the route.");
	},
});

/** The decision that this form replaces is being read again: the member still writes, and Record waits for the read. */
export const WaitsForTheDecisionRead = meta.story({
	args: { hold: "READING", replaces: SEEN, draft: { state: "OPEN", note: "We walked the route." } },
	play: async ({ args, canvas }) => {
		const record = canvas.getByRole("button", { name: "Record" });
		await expect(record).toHaveAccessibleDescription(
			"Reading the team’s latest decision. You can record when it has loaded.",
		);
		await userEvent.click(record);
		await expect(args.onRecord).not.toHaveBeenCalled();
		const note = canvas.getByRole("textbox", { name: "Note" });
		await userEvent.type(note, " More.");
		await expect(note).toHaveValue("We walked the route. More.");
	},
});

/** The read of the decision failed, so the decision that the form shows may be old: Record waits for a Retry. */
export const WaitsForTheFailedRead = meta.story({
	args: {
		hold: "READ_FAILED",
		replaces: SEEN,
		draft: { state: "OPEN", note: "We walked the route." },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Record" })).toHaveAccessibleDescription(
			"The team’s decisions could not load. Retry them, then record yours.",
		);
		await expect(canvas.getByRole("textbox", { name: "Note" })).not.toHaveAttribute("readonly");
	},
});

/** Closing the form drops the note, and the form says so before the member does it. */
export const SaysThatClosingDiscards = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Closing this form discards your note.")).toBeVisible();
	},
});

/** The decision changed before Record: nothing was overwritten, and the form says what to do next. */
export const SupersededError = meta.story({
	args: { recordError: "SUPERSEDED" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Someone recorded a newer decision. Check it, then record yours again."),
		).toBeVisible();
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
