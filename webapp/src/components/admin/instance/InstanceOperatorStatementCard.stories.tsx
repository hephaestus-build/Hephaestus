import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn } from "storybook/test";

import { InstanceOperatorStatementCard } from "./InstanceOperatorStatementCard";

const meta = {
	component: InstanceOperatorStatementCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			pending: false,
			statement: {
				name: "Example University",
				statementUrl: "https://example.org/operator",
				notEmployer: true,
				supportResources: "Talk to the student counselling service: https://example.org/help",
				etag: '"3"',
			},
		},
		onSave: fn(),
	},
} satisfies Meta<typeof InstanceOperatorStatementCard>;

export default meta;
type Story = StoryObj<typeof meta>;

const SWITCH = "Not the employer of the people who use this server";

/** Clearing a text sends null; the declaration is withdrawn with the switch. */
export const Filled: Story = {
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.clear(canvas.getByLabelText("Statement address"));
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(args.onSave).toHaveBeenCalledWith({
			name: "Example University",
			statementUrl: null,
			notEmployer: false,
			supportResources: "Talk to the student counselling service: https://example.org/help",
		});
	},
};

/** Nothing set yet: every field is empty and the declaration is off. */
export const Empty: Story = {
	args: {
		state: { status: "ready", pending: false, statement: { notEmployer: false, etag: '"0"' } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText("Name")).toHaveValue("");
		await expect(canvas.getByRole("switch", { name: SWITCH })).not.toBeChecked();
	},
};

/** The declaration needs a name, so the form says so and sends nothing. */
export const DeclarationWithoutName: Story = {
	args: {
		state: { status: "ready", pending: false, statement: { notEmployer: false, etag: '"0"' } },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.type(canvas.getByLabelText("Name"), "   ");
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(
			canvas.getByText("Enter a name before you declare that it is not the employer."),
		).toBeVisible();
		await expect(canvas.getByLabelText("Name")).toHaveAttribute("aria-invalid", "true");
		await expect(args.onSave).not.toHaveBeenCalled();
	},
};

export const Saving: Story = {
	args: {
		state: {
			status: "ready",
			pending: true,
			statement: { name: "Example University", notEmployer: false, etag: '"3"' },
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Save/u }));
		await expect(args.onSave).not.toHaveBeenCalled();
	},
};

export const Loading: Story = {
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Save" })).toBeNull();
	},
};

export const Failed: Story = {
	args: { state: { status: "error", error: new Error("Network down"), onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Retry/u })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Save" })).toBeNull();
	},
};

/** A failed refresh keeps the last statement and says it may be out of date. */
export const RefreshFailed: Story = {
	args: {
		state: {
			status: "ready",
			pending: false,
			statement: { name: "Example University", notEmployer: false, etag: '"3"' },
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This statement may be out of date")).toBeVisible();
		await expect(canvas.getByLabelText("Name")).toHaveValue("Example University");
	},
};

export const Dark: Story = {
	globals: { theme: "dark" },
};
