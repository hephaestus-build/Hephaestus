import { expect, fn, screen, userEvent, waitFor } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DialogExample, renderDialog } from "@/stories/DialogExample";
import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { deferred } from "@/test/async";

import { managedEntries } from "./learning-fixtures";
import { NewLearningEntryDialog } from "./NewLearningEntryDialog";

const competencies = managedEntries.filter(({ kind }) => kind === "COMPETENCY");

const meta = preview.meta({
	component: NewLearningEntryDialog,
	render: renderDialog(NewLearningEntryDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		kind: "PRACTICE",
		open: true,
		competencies,
		keysInUse: new Set(managedEntries.map(({ key }) => key)),
		pending: false,
		onOpenChange: fn(),
		onCreate: fn(async () => true),
	},
	argTypes: { competencies: { control: false }, keysInUse: { control: false } },
});

/**
 * The key follows the name while the admin types. A practice can stand under any competency, also
 * one that members do not see yet.
 */
export const Default = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByRole("heading", { name: "New practice" }));
		await userEvent.type(screen.getByRole("textbox", { name: "Name" }), "Review within a day");
		await expect(screen.getByRole("textbox", { name: "Key" })).toHaveValue("review-within-a-day");
		await userEvent.click(screen.getByRole("checkbox", { name: "Working together" }));
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			kind: "PRACTICE",
			key: "review-within-a-day",
			name: "Review within a day",
			competencies: ["working-together"],
		});
		await waitFor(async () => expect(args.onOpenChange).toHaveBeenCalledWith(false));
	},
});

/** A competency needs a name and a key. Its mark and its practices come on the list. */
export const Competency = meta.story({
	args: { kind: "COMPETENCY" },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByRole("heading", { name: "New competency" }));
		await expect(screen.queryByRole("checkbox")).toBeNull();
		await userEvent.type(screen.getByRole("textbox", { name: "Name" }), " Écrire des tests ");
		await userEvent.click(screen.getByRole("button", { name: "Create competency" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			kind: "COMPETENCY",
			key: "ecrire-des-tests",
			name: "Écrire des tests",
			competencies: [],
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
			screen.getByText(
				"A competency or a practice of this workspace has this key. Choose another.",
			),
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

const [firstCompetency, secondCompetency] = competencies;
if (firstCompetency === undefined || secondCompetency === undefined) {
	throw new Error("The Learning fixtures have fewer than two competencies");
}

/**
 * Another admin deleted a competency that this admin had chosen. Its box is gone, so the dialog says
 * that the practice is created without it, and sends the rest.
 */
export const ChosenCompetencyIsGone = meta.story({
	render: (args) => (
		<Stateful initial={args.competencies}>
			{(here, setHere) => (
				<NewLearningEntryDialog
					{...args}
					competencies={here}
					onCreate={async (entry) => {
						// The first press stands for the read that no longer has the competency.
						if (here.length === args.competencies.length) {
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
		await userEvent.click(screen.getByRole("checkbox", { name: firstCompetency.name }));
		await userEvent.click(screen.getByRole("checkbox", { name: secondCompetency.name }));
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));

		await expect(await screen.findByText(/is no longer in this workspace/u)).toHaveTextContent(
			`${firstCompetency.name} is no longer in this workspace. The practice is created without it.`,
		);
		await userEvent.click(screen.getByRole("button", { name: "Create practice" }));
		await expect(args.onCreate).toHaveBeenCalledWith(
			expect.objectContaining({ competencies: [secondCompetency.key] }),
		);
	},
});

/** A competency can have the key "name" or "key". Its box keeps its own label, and so does each field. */
export const CompetencyKeysLikeTheFields = meta.story({
	args: {
		competencies: [
			{ ...firstCompetency, key: "name", name: "Naming things" },
			{ ...secondCompetency, key: "key", name: "Key decisions" },
		],
	},
	play: async () => {
		const name = await screen.findByRole("textbox", { name: "Name" });
		const naming = screen.getByRole("checkbox", { name: "Naming things" });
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

/** A workspace without a competency offers none to choose. The practice then stands under Other. */
export const NoCompetencies = meta.story({
	args: { competencies: [] },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("heading", { name: "New practice" }));
		await expect(screen.queryByRole("group", { name: "Competencies" })).toBeNull();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** Long names of competencies wrap beside each box, and a long name gives a key of 64 characters at most. */
export const LongNames = meta.story({
	args: {
		competencies: competencies.map((competency) => ({
			...competency,
			name: `${competency.name}: ${longName}`,
		})),
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await userEvent.type(await screen.findByRole("textbox", { name: "Name" }), longName);
		await expect(screen.getByRole("textbox", { name: "Key" })).toHaveValue(
			"explaining-the-reasons-for-a-decision-so-that-a-teammate-who-joi",
		);
	},
});
