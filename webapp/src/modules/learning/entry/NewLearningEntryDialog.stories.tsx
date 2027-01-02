import { expect, fn, screen, userEvent, waitFor } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DialogExample, renderDialog } from "@/stories/DialogExample";
import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { deferred } from "@/test/async";

import { managedEntries } from "./manage-examples";
import { NewLearningEntryDialog } from "./NewLearningEntryDialog";

const meta = preview.meta({
	component: NewLearningEntryDialog,
	render: renderDialog(NewLearningEntryDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		types: ["PRACTICE", "GUIDE", "EXAMPLE", "CASE"],
		open: true,
		entries: managedEntries,
		pending: false,
		onOpenChange: fn(),
		onCreate: fn(async () => true),
	},
	argTypes: { types: { control: false }, entries: { control: false } },
});

/**
 * Four types to choose, each with what sets it apart. The key follows the name while the admin types.
 * What the entry helps with can wait, so it stands folded.
 */
export const Default = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByRole("heading", { name: "New practice" }));
		await userEvent.type(screen.getByRole("textbox", { name: "Name" }), "Review within a day");
		await expect(screen.getByRole("textbox", { name: "Key" })).toHaveValue("review-within-a-day");
		await userEvent.click(screen.getByRole("button", { name: "Helps with" }));
		await userEvent.click(await screen.findByRole("checkbox", { name: "Working together" }));
		await expect(screen.getByRole("button", { name: "Helps with (1)" })).toBeVisible();
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			type: "PRACTICE",
			key: "review-within-a-day",
			name: "Review within a day",
			helpsWith: ["working-together"],
		});
		await waitFor(async () => expect(args.onOpenChange).toHaveBeenCalledWith(false));
	},
});

/** Another type keeps what the admin typed and chose, as far as the new type allows it. */
export const ChangeTheType = meta.story({
	play: async ({ args }) => {
		await userEvent.type(await screen.findByRole("textbox", { name: "Name" }), "Stack your work");
		await userEvent.click(screen.getByRole("radio", { name: "Guide" }));
		await expect(screen.getByRole("heading", { name: "New guide" })).toBeVisible();
		await userEvent.click(screen.getByRole("button", { name: "Helps with" }));
		await userEvent.click(
			await screen.findByRole("checkbox", { name: "Keep the change reviewable" }),
		);
		await userEvent.click(screen.getByRole("checkbox", { name: "Working together" }));
		// A practice cannot help with another practice.
		await userEvent.click(screen.getByRole("radio", { name: "Practice" }));
		await expect(screen.queryByRole("checkbox", { name: "Keep the change reviewable" })).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			type: "PRACTICE",
			key: "stack-your-work",
			name: "Stack your work",
			helpsWith: ["working-together"],
		});
	},
});

/** A competency helps with nothing. With one type, there is nothing to choose. */
export const Competency = meta.story({
	args: { types: ["COMPETENCY"] },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByRole("heading", { name: "New competency" }));
		await expect(screen.queryByRole("button", { name: /^Helps with/u })).toBeNull();
		await expect(screen.queryByRole("radio")).toBeNull();
		await userEvent.type(screen.getByRole("textbox", { name: "Name" }), " Écrire des tests ");
		await userEvent.click(screen.getByRole("button", { name: "Create competency" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			type: "COMPETENCY",
			key: "ecrire-des-tests",
			name: "Écrire des tests",
			helpsWith: [],
		});
	},
});

/** A key that the admin typed stays when the name changes afterwards. */
export const OwnKey = meta.story({
	play: async ({ args }) => {
		const name = await screen.findByRole("textbox", { name: "Name" });
		const key = screen.getByRole("textbox", { name: "Key" });
		await userEvent.type(name, "Review");
		await userEvent.clear(key);
		await userEvent.type(key, "fast-review");
		await userEvent.type(name, " within a day");
		await expect(key).toHaveValue("fast-review");
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(args.onCreate).toHaveBeenCalledWith(
			expect.objectContaining({ key: "fast-review", name: "Review within a day" }),
		);
	},
});

/** Create without a name sends nothing. The name says what it needs and takes the focus. */
export const WithoutAName = meta.story({
	play: async ({ args }) => {
		await userEvent.click(await screen.findByRole("button", { name: "Create practice" }));
		const name = screen.getByRole("textbox", { name: "Name" });
		await expect(name).toBeInvalid();
		await expect(screen.getByText("Give the practice a name.")).toBeVisible();
		await waitFor(async () => expect(name).toHaveFocus());
		await expect(args.onCreate).not.toHaveBeenCalled();

		await userEvent.type(name, "Review within a day");
		await expect(name).toBeValid();
		await expect(screen.queryByText("Give the practice a name.")).toBeNull();
	},
});

/**
 * The workspace has a practice with the key that the name gives. The admin reads that before
 * anything is sent, and changes the key.
 */
export const KeyInUse = meta.story({
	play: async ({ args }) => {
		await userEvent.type(await screen.findByRole("textbox", { name: "Name" }), "Ask early");
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		const key = screen.getByRole("textbox", { name: "Key" });
		await expect(key).toBeInvalid();
		await expect(
			screen.getByText("Something else in Learning has this key. Choose another."),
		).toBeVisible();
		await waitFor(async () => expect(key).toHaveFocus());
		await expect(args.onCreate).not.toHaveBeenCalled();

		await userEvent.type(key, "-on");
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(args.onCreate).toHaveBeenCalledWith(
			expect.objectContaining({ key: "ask-early-on" }),
		);
	},
});

/** A key with a capital letter, a space or fewer than three characters is not sent. */
export const KeyOfTheWrongShape = meta.story({
	play: async ({ args }) => {
		await userEvent.type(await screen.findByRole("textbox", { name: "Name" }), "QA");
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(
			screen.getByText(
				"Use 3 to 64 lowercase letters and digits, with single hyphens between them.",
			),
		).toBeVisible();
		await expect(args.onCreate).not.toHaveBeenCalled();
	},
});

/** The server refused, and the host said why. The dialog stays open with what the admin typed. */
export const CreateRefused = meta.story({
	args: { onCreate: fn(async () => false) },
	play: async ({ args }) => {
		const name = await screen.findByRole("textbox", { name: "Name" });
		await userEvent.type(name, "Review within a day");
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await waitFor(async () => expect(args.onCreate).toHaveBeenCalledTimes(1));
		await expect(args.onOpenChange).not.toHaveBeenCalled();
		await expect(name).toHaveValue("Review within a day");
	},
});

/** The answer of the server that a play holds back. */
let created = deferred<boolean>();

/**
 * While the server creates the practice, Escape does not close the dialog and the corner has no
 * Close. So a refusal finds the form with what the admin typed.
 */
export const RefusedAfterEscape = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(pending, setPending) => (
				<DialogExample onOpenChange={args.onOpenChange}>
					{({ open, onOpenChange }) => (
						<NewLearningEntryDialog
							{...args}
							open={open}
							onOpenChange={onOpenChange}
							pending={pending}
							onCreate={async (entry) => {
								void args.onCreate(entry);
								created = deferred<boolean>();
								setPending(true);
								const answer = await created.promise;
								setPending(false);
								return answer;
							}}
						/>
					)}
				</DialogExample>
			)}
		</Stateful>
	),
	play: async ({ args }) => {
		const name = await screen.findByRole("textbox", { name: "Name" });
		await userEvent.type(name, "Review within a day");
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(await screen.findByRole("button", { name: "Creating…" })).toBeVisible();
		await expect(screen.queryByRole("button", { name: "Close" })).toBeNull();

		await userEvent.keyboard("{Escape}");
		await expect(args.onOpenChange).not.toHaveBeenCalled();
		created.resolve(false);

		await expect(await screen.findByRole("button", { name: "Create practice" })).toBeEnabled();
		await expect(name).toHaveValue("Review within a day");
	},
});

const [firstCompetency, secondCompetency] = managedEntries;
if (firstCompetency === undefined || secondCompetency === undefined) {
	throw new Error("The Learning fixtures have fewer than two competencies");
}

/**
 * Another admin deleted a competency that this admin had chosen. Its box is gone, so the dialog says
 * that the practice is created without it, and sends the rest.
 */
export const ChosenCompetencyIsGone = meta.story({
	render: (args) => (
		<Stateful initial={args.entries}>
			{(here, setHere) => (
				<NewLearningEntryDialog
					{...args}
					entries={here}
					onCreate={async (entry) => {
						// The first press stands for the read that no longer has the competency.
						if (here.length === args.entries.length) {
							setHere(here.filter(({ key }) => key !== firstCompetency.key));
							return false;
						}
						return args.onCreate(entry);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args }) => {
		await userEvent.type(await screen.findByRole("textbox", { name: "Name" }), "Review early");
		await userEvent.click(screen.getByRole("button", { name: "Helps with" }));
		await userEvent.click(await screen.findByRole("checkbox", { name: firstCompetency.name }));
		await userEvent.click(screen.getByRole("checkbox", { name: secondCompetency.name }));
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));

		await expect(await screen.findByText(/is no longer in this workspace/u)).toHaveTextContent(
			`${firstCompetency.name} is no longer in this workspace. The practice is created without it.`,
		);
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(args.onCreate).toHaveBeenCalledWith(
			expect.objectContaining({ helpsWith: [secondCompetency.key] }),
		);
	},
});

/** A competency can have the key "name" or "key". Its box keeps its own label, and so does each field. */
export const CompetencyKeysLikeTheFields = meta.story({
	args: {
		entries: [
			{ ...firstCompetency, key: "name", name: "Naming things" },
			{ ...secondCompetency, key: "key", name: "Key decisions" },
		],
	},
	play: async () => {
		const name = await screen.findByRole("textbox", { name: "Name" });
		await userEvent.click(screen.getByRole("button", { name: "Helps with" }));
		const naming = await screen.findByRole("checkbox", { name: "Naming things" });
		const decisions = screen.getByRole("checkbox", { name: "Key decisions" });
		await userEvent.click(screen.getByText("Naming things"));
		await expect(naming).toBeChecked();
		await expect(decisions).not.toBeChecked();
		await expect(name).not.toHaveFocus();
		await expect(screen.getByRole("textbox", { name: "Key" })).toBeVisible();
	},
});

export const Creating = meta.story({
	args: { pending: true },
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Creating…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(screen.getByRole("textbox", { name: "Name" })).toBeDisabled();
	},
});

/** An empty workspace has nothing that the new entry could help with. */
export const NothingToHelpWith = meta.story({
	args: { entries: [] },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("heading", { name: "New practice" }));
		await expect(screen.queryByRole("button", { name: /^Helps with/u })).toBeNull();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** Long names wrap beside each box, and a long name gives a key of 64 characters at most. */
export const LongNames = meta.story({
	args: {
		entries: managedEntries.map((entry) => ({ ...entry, name: `${entry.name}: ${longName}` })),
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await userEvent.type(await screen.findByRole("textbox", { name: "Name" }), longName);
		await expect(screen.getByRole("textbox", { name: "Key" })).toHaveValue(
			"explaining-the-reasons-for-a-decision-so-that-a-teammate-who-joi",
		);
		await userEvent.click(screen.getByRole("button", { name: "Helps with" }));
		await expectSettledVisible(
			await screen.findByRole("checkbox", { name: `Limiting work to one thing: ${longName}` }),
		);
	},
});
