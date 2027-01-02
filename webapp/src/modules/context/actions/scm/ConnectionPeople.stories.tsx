import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ConnectionPeople } from "./ConnectionPeople";

const OFF = {
	status: "ready",
	enabled: false,
	setsRoles: false,
	listed: 42,
	joining: 12,
	onlyThroughThis: 0,
} as const;
const ON = { ...OFF, enabled: true, joining: 2, onlyThroughThis: 3 } as const;
const JOIN = { name: "People from GitHub can join" };

const meta = preview.meta({
	component: ConnectionPeople,
	parameters: { layout: "padded" },
	args: {
		tool: { name: "GitHub", admins: "Owners of the GitHub organization" },
		people: OFF,
		onChange: fn(),
	},
});

/** The switch asks first: many people can get access at once. */
export const Off = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const join = canvas.getByRole("switch", JOIN);
		await expect(join).not.toBeChecked();
		await expect(join).toHaveAccessibleDescription(
			/GitHub lists 42 people, and 12 would join. The people who are members now stay/u,
		);
		await userEvent.click(join);
		const question = within(await screen.findByRole("alertdialog"));
		await expect(question.getByText(/12 people become members after the next sync/u)).toBeVisible();
		await expect(args.onChange).not.toHaveBeenCalled();
		await userEvent.click(question.getByRole("button", { name: "Let people join" }));
		await expect(args.onChange).toHaveBeenCalledWith(true);
		// The switch moves when the server confirms the change.
		await expect(join).not.toBeChecked();
	},
});

/** Turning it off ends memberships, so the question says how many, and who stays. */
export const On = meta.story({
	args: { people: ON },
	play: async ({ args, canvas, userEvent }) => {
		const join = canvas.getByRole("switch", JOIN);
		await expect(join).toBeChecked();
		await expect(join).toHaveAccessibleDescription(
			/2 join at the next sync. If you turn this off, 3 members lose access/u,
		);
		await userEvent.click(join);
		const question = within(await screen.findByRole("alertdialog"));
		await expect(question.getByText(/Right away, 3 members lose access/u)).toBeVisible();
		await userEvent.click(question.getByRole("button", { name: "Cancel" }));
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

/** One connection of a workspace also gives the admin role. Turning it off takes that role back. */
export const SetsRoles = meta.story({
	args: {
		tool: { name: "GitLab", admins: "Maintainers and owners of the GitLab group" },
		people: { ...ON, setsRoles: true, joining: 0 },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "People from GitLab can join" }));
		const question = within(await screen.findByRole("alertdialog"));
		await expect(
			question.getByText(/admins who got that role from GitLab become members/u),
		).toBeVisible();
	},
});

/** Before the first sync, and while the provider does not answer, a missing number is never a zero. */
export const NumbersUnknown = meta.story({
	args: { people: { status: "ready", enabled: false, setsRoles: false, onlyThroughThis: 0 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", JOIN)).toHaveAccessibleDescription(
			/We do not know yet how many people GitHub lists/u,
		);
	},
});

export const Loading = meta.story({
	args: { people: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
		await expect(canvas.getByRole("region", { name: "Members" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const LoadFailed = meta.story({
	args: {
		people: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /try again|retry/iu }));
		await expect(args.people.status === "error" && args.people.onRetry).toHaveBeenCalledOnce();
	},
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ args, canvas, userEvent }) => {
		const join = canvas.getByRole("switch", JOIN);
		await expect(join).toHaveAttribute("aria-busy", "true");
		await userEvent.click(join);
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

/** The server refused the change, so the switch keeps the saved choice and says why. */
export const SaveRefused = meta.story({
	args: {
		people: ON,
		saveError: "Another request changes one of the members. Nothing changed. Try again.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(/Nothing changed/u);
		await expect(canvas.getByRole("switch", JOIN)).toBeChecked();
	},
});

export const Narrow = meta.story({
	args: { people: { ...ON, setsRoles: true } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
