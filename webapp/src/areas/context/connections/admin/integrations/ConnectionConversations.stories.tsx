import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ConnectionConversations } from "./ConnectionConversations";

const meta = preview.meta({
	component: ConnectionConversations,
	parameters: { layout: "padded" },
	args: {
		integration: "GitHub",
		conversations: { status: "ready", shared: { enabled: true } },
		onChange: fn(),
	},
});

/** A connection shows only what its integration supports: GitHub has no direct messages. */
export const GitHub = meta.story({
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).toBeChecked();
		await expect(shared).toHaveAccessibleDescription(
			/comments and answers in the repositories of this connection/u,
		);
		await expect(
			canvas.queryByRole("switch", { name: "Private conversations" }),
		).not.toBeInTheDocument();
		await userEvent.click(shared);
		await expect(args.onChange).toHaveBeenCalledOnce();
		await expect(args.onChange).toHaveBeenCalledWith("shared", false);
		// The switch moves when the server confirms the change.
		await expect(shared).toBeChecked();
	},
});

export const GitLab = meta.story({
	args: { integration: "GitLab" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch")).toHaveAccessibleDescription(
			/in the projects of this connection/u,
		);
	},
});

export const Outline = meta.story({
	args: { integration: "Outline" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch")).toHaveAccessibleDescription(
			/in the collections of this connection/u,
		);
	},
});

export const Figma = meta.story({
	args: { integration: "Figma" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch")).toHaveAccessibleDescription(
			/in the files of this connection/u,
		);
	},
});

/** Only Slack has direct messages, so only Slack has the second switch. */
export const Slack = meta.story({
	args: {
		integration: "Slack",
		conversations: { status: "ready", shared: { enabled: true }, private: { enabled: false } },
	},
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByRole("switch", { name: "Shared conversations" }),
		).toHaveAccessibleDescription(/answers in the channels of this connection/u);
		const direct = canvas.getByRole("switch", { name: "Private conversations" });
		await expect(direct).not.toBeChecked();
		await expect(direct).toHaveAccessibleDescription(
			/Each person must allow direct messages first/u,
		);
		await userEvent.click(direct);
		await expect(args.onChange).toHaveBeenCalledWith("private", true);
	},
});

export const SharedOff = meta.story({
	args: { conversations: { status: "ready", shared: { enabled: false } } },
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).not.toBeChecked();
		await expect(canvas.queryByText(/^Off for/u)).not.toBeInTheDocument();
		await userEvent.click(shared);
		await expect(args.onChange).toHaveBeenCalledWith("shared", true);
	},
});

/** The organization turned Mentoring off. The switch shows the value of the connection, and says why nothing is written. */
export const OffForTheOrganization = meta.story({
	args: {
		integration: "Slack",
		conversations: {
			status: "ready",
			shared: { enabled: true, offAbove: "organization" },
			private: { enabled: true, offAbove: "organization" },
		},
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getAllByText("Off for the organization")).toHaveLength(2);
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).toBeChecked();
		await expect(shared).toHaveAccessibleDescription(
			/^Off for the organization An organization admin turned Mentoring off, so Hephaestus writes nothing here\. This switch keeps its value\./u,
		);
		await userEvent.click(shared);
		await expect(args.onChange).toHaveBeenCalledWith("shared", false);
	},
});

/** Only the shared conversations are off for the workspace, so only that switch says so. */
export const OffForTheWorkspace = meta.story({
	args: {
		integration: "Slack",
		conversations: {
			status: "ready",
			shared: { enabled: true, offAbove: "workspace" },
			private: { enabled: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Off for the workspace")).toHaveLength(1);
		await expect(
			canvas.getByRole("switch", { name: "Shared conversations" }),
		).toHaveAccessibleDescription(
			/Shared conversations are off in the Mentoring settings of this workspace/u,
		);
		await expect(
			canvas.getByRole("switch", { name: "Private conversations" }),
		).not.toHaveAccessibleDescription(/Mentoring settings/u);
	},
});

/** The keyboard reaches both switches in order, and Space changes the one that has focus. */
export const ByKeyboard = meta.story({
	args: {
		integration: "Slack",
		conversations: { status: "ready", shared: { enabled: true }, private: { enabled: true } },
	},
	play: async ({ args, canvas }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("switch", { name: "Shared conversations" })).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("switch", { name: "Private conversations" })).toHaveFocus();
		await userEvent.keyboard(" ");
		await expect(args.onChange).toHaveBeenCalledWith("private", false);
	},
});

/** While one change is on its way, neither switch takes another. */
export const Saving = meta.story({
	args: {
		integration: "Slack",
		conversations: { status: "ready", shared: { enabled: true }, private: { enabled: true } },
		saving: "shared",
	},
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).toHaveAttribute("aria-busy", "true");
		await userEvent.click(shared);
		await userEvent.click(canvas.getByRole("switch", { name: "Private conversations" }));
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { conversations: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Conversations" })).toBeVisible();
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		conversations: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the conversation settings")).toBeVisible();
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
	},
});

/** Someone who may not read the settings is told so, with no Retry that would be refused again. */
export const NoPermission = meta.story({
	args: {
		conversations: { status: "error", error: { status: 403 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("You do not have access to the conversation settings"),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		integration: "Slack",
		conversations: {
			status: "ready",
			shared: { enabled: true, offAbove: "workspace" },
			private: { enabled: true, offAbove: "organization" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Private conversations" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	args: {
		conversations: { status: "ready", shared: { enabled: true, offAbove: "organization" } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Off for the organization")).toBeVisible();
	},
});
