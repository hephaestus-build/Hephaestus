import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { PeopleExceptions } from "./PeopleExceptions";

const accounts = {
	exception: "accounts-without-member",
	names: ["Ada Lindqvist", "kofi-mensah", "Mei Tanaka"],
	more: true,
} as const;
const members = {
	exception: "members-without-account",
	names: ["Jonas Weber", "Priya Raman"],
	more: false,
} as const;

const meta = preview.meta({
	component: PeopleExceptions,
	args: {
		groups: [accounts, members],
		listLink: (exception) => <a href={`?show=${exception}`} />,
	},
});

/** Each group names the first people, says what is not set up and the next step, and opens its list. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const strip = within(canvas.getByRole("region", { name: "Accounts to connect" }));
		const [first, second] = strip.getAllByRole("listitem");
		await expect(first).toHaveTextContent("Ada Lindqvist, kofi-mensah, Mei Tanaka and more");
		await expect(second).toHaveTextContent("Jonas Weber and Priya Raman");
		// The list has no total, so no group shows a number.
		await expect(strip.queryByText(/\d/u)).toBeNull();
		await userEvent.tab();
		await expect(strip.getByRole("link", { name: "Show these accounts" })).toHaveFocus();
		await expect(strip.getByRole("link", { name: "Show these accounts" })).toHaveAttribute(
			"href",
			"?show=accounts-without-member",
		);
		await userEvent.tab();
		await expect(strip.getByRole("link", { name: "Show these members" })).toHaveFocus();
	},
});

export const OneGroup = meta.story({
	args: { groups: [members] },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		await expect(canvas.queryByText("Accounts without a member")).toBeNull();
	},
});

/** Everything is set up: the strip is not there, and nothing holds its place. */
export const NothingToSetUp = meta.story({
	args: { groups: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("region", { name: "Accounts to connect" })).toBeNull();
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});

/** A strip that is absent would say that nothing is open. A failed read says that it is not known. */
export const ReadFailed = meta.story({
	args: {
		groups: [],
		failure: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Couldn’t load the accounts to connect")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.failure?.onRetry).toHaveBeenCalledOnce();
	},
});

/** One group answered and the other did not: the strip shows what it has and says what is missing. */
export const OneReadFailed = meta.story({
	args: {
		groups: [accounts],
		failure: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load the accounts to connect")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
	},
});

export const LongNames = meta.story({
	args: {
		groups: [
			{
				...accounts,
				names: [
					"Maximilian-Alexander von Hohenzollern-Sigmaringen",
					"a-very-long-account-name-without-any-space-that-a-tool-allowed-once",
					"Wolfeschlegelsteinhausenbergerdorff",
				],
			},
			members,
		],
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
