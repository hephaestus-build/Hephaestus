import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { PeopleExceptions } from "./PeopleExceptions";

const members = {
	exception: "members-without-account",
	names: ["Jonas Weber", "Priya Raman", "Mei Tanaka"],
	more: true,
} as const;

const meta = preview.meta({
	component: PeopleExceptions,
	args: {
		groups: [members],
		listLink: (exception) => <a href={`?show=${exception}`} />,
	},
});

/** The group names the first members, says what is not set up and the next step, and opens its list. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const strip = within(canvas.getByRole("region", { name: "Accounts to connect" }));
		await expect(strip.getByRole("listitem")).toHaveTextContent(
			"Jonas Weber, Priya Raman, Mei Tanaka and more",
		);
		await expect(
			strip.getByRole("heading", { level: 3, name: "Members with an account to connect" }),
		).toBeVisible();
		// The list has no total, so the group shows no number.
		await expect(strip.queryByText(/\d/u)).toBeNull();
		await userEvent.tab();
		const link = strip.getByRole("link", { name: "Show these members" });
		await expect(link).toHaveFocus();
		await expect(link).toHaveAttribute("href", "?show=members-without-account");
	},
});

/** Two members, so the names end without "and more". */
export const FewMembers = meta.story({
	args: { groups: [{ ...members, names: ["Jonas Weber", "Priya Raman"], more: false }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("listitem")).toHaveTextContent("Jonas Weber and Priya Raman");
		await expect(canvas.queryByText(/and more/u)).toBeNull();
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

export const LongNames = meta.story({
	args: {
		groups: [
			{
				...members,
				names: [
					"Maximilian-Alexander von Hohenzollern-Sigmaringen",
					"a-very-long-account-name-without-any-space-that-a-tool-allowed-once",
					"Wolfeschlegelsteinhausenbergerdorff",
				],
			},
		],
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Show these members" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
