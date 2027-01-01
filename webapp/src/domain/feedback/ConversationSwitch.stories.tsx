import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";
import { ConversationSwitch } from "./ConversationSwitch";

const meta = preview.meta({
	component: ConversationSwitch,
	parameters: { layout: "padded" },
	args: {
		label: "Shared conversations",
		enabled: true,
		onChange: fn(),
		on: "Hephaestus comments and answers in the repositories of this connection. Everybody who can read the work can read that.",
		off: "When this is off, Hephaestus writes nothing there. Reviews still run, and their Checks and Findings are in Hephaestus.",
		silent: "Hephaestus writes nothing here",
	},
});

/** The description says what Hephaestus does, and what changes when the switch is off. */
export const On = meta.story({
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).toBeChecked();
		await expect(shared).toHaveAccessibleDescription(
			/When this is off, Hephaestus writes nothing/u,
		);
		await expect(getComputedStyle(shared).backgroundColor).toBe(themeColor(shared, "primary"));
		await userEvent.click(shared);
		await expect(args.onChange).toHaveBeenCalledOnce();
		await expect(args.onChange).toHaveBeenCalledWith(false);
		// The switch moves when the server confirms the change.
		await expect(shared).toBeChecked();
	},
});

export const Off = meta.story({
	args: { enabled: false },
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).not.toBeChecked();
		await expect(canvas.queryByText(/^Off for/u)).not.toBeInTheDocument();
		await userEvent.click(shared);
		await expect(args.onChange).toHaveBeenCalledWith(true);
	},
});

/**
 * The organization turned Mentoring off. The switch keeps the value of its own level, without the
 * active colour, and the words beside it say which level is off.
 */
export const OffForTheOrganization = meta.story({
	args: { offAbove: "organization" },
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).toBeChecked();
		await expect(shared).toHaveAccessibleDescription(
			/^Off for the organization An organization admin turned Mentoring off, so Hephaestus writes nothing here\. This switch keeps its value\./u,
		);
		await expect(shared).not.toHaveAccessibleDescription(/When this is off/u);
		await expect(getComputedStyle(shared).backgroundColor).toBe(
			themeColor(shared, "muted-foreground"),
		);
		await userEvent.click(shared);
		await expect(args.onChange).toHaveBeenCalledWith(false);
	},
});

/** A connection whose workspace turned the conversations off. */
export const OffForTheWorkspace = meta.story({
	args: {
		label: "Private conversations",
		offAbove: "workspace",
		on: "People write with Hephaestus in direct messages in Slack, which only they can read.",
		off: "When this is off, nobody can write with Hephaestus there.",
		silent: "nobody can write with Hephaestus in a direct message",
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("switch", { name: "Private conversations" }),
		).toHaveAccessibleDescription(
			/^Off for the workspace Private conversations are off in the Mentoring settings of this workspace, so nobody can write with Hephaestus in a direct message\./u,
		);
	},
});

/** Off at this level and off above: the switch is off, and the words still say which level is off. */
export const OffHereAndAbove = meta.story({
	args: { enabled: false, offAbove: "organization" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Shared conversations" })).not.toBeChecked();
		await expect(canvas.getByText("Off for the organization")).toBeVisible();
	},
});

/** While the change is on its way, the switch takes no other. */
export const Saving = meta.story({
	args: { pending: true },
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).toHaveAttribute("aria-busy", "true");
		await userEvent.click(shared);
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { offAbove: "organization" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Off for the organization")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	args: { offAbove: "workspace" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Off for the workspace")).toBeVisible();
	},
});
