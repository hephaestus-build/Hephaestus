import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { MentoringSettings } from "./MentoringSettings";

const meta = preview.meta({
	component: MentoringSettings,
	parameters: { layout: "padded" },
	args: {
		workspaceSlug: "acme",
		conversations: { status: "ready", shared: true, private: true },
		onChange: fn(),
	},
});

/** Both on. Each switch says who can read the conversation and what stops when it is off. */
export const Default = meta.story({
	render: (args) => (
		<StatefulPatch initial={{ shared: true, private: true }}>
			{(values, patch) => (
				<MentoringSettings
					{...args}
					conversations={{ status: "ready", ...values }}
					onChange={(audience, enabled) => {
						args.onChange(audience, enabled);
						patch({ [audience]: enabled });
					}}
				/>
			)}
		</StatefulPatch>
	),
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		const own = canvas.getByRole("switch", { name: "Private conversations" });
		await expect(shared).toHaveAccessibleDescription(
			/Everybody who can read the work or the channel can read that\. When this is off, Hephaestus writes nothing there\./u,
		);
		await expect(own).toHaveAccessibleDescription(
			/Only that person can read it\. When this is off, nobody can write with Hephaestus in private\./u,
		);
		await expect(canvas.getByRole("link", { name: "Integrations" })).toHaveAttribute(
			"href",
			"/w/acme/admin/integrations",
		);

		shared.focus();
		await userEvent.keyboard(" ");
		await expect(args.onChange).toHaveBeenLastCalledWith("shared", false);
		await expect(shared).not.toBeChecked();
		await expect(own).toBeChecked();

		await userEvent.tab();
		await expect(own).toHaveFocus();
		await userEvent.keyboard(" ");
		await expect(args.onChange).toHaveBeenLastCalledWith("private", false);
		await expect(own).not.toBeChecked();
	},
});

/** Hephaestus still reads and reviews, and people still write with it in private. */
export const SharedOff = meta.story({
	args: { conversations: { status: "ready", shared: false, private: true } },
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		await expect(shared).not.toBeChecked();
		await expect(shared).toHaveAccessibleDescription(
			/Reviews still run, and their Checks and Findings are in Hephaestus\./u,
		);
		await userEvent.click(shared);
		await expect(args.onChange).toHaveBeenCalledWith("shared", true);
	},
});

export const PrivateOff = meta.story({
	args: { conversations: { status: "ready", shared: true, private: false } },
	play: async ({ args, canvas }) => {
		const own = canvas.getByRole("switch", { name: "Private conversations" });
		await expect(own).not.toBeChecked();
		await expect(own).toHaveAccessibleDescription(
			/Each person can still read, export and erase earlier messages\./u,
		);
		await userEvent.click(own);
		await expect(args.onChange).toHaveBeenCalledWith("private", true);
	},
});

/**
 * The organization turned Mentoring off. Each switch keeps the value of the workspace and says which
 * level is off.
 */
export const OffForTheOrganization = meta.story({
	args: {
		offForOrganization: true,
		conversations: { status: "ready", shared: true, private: false },
	},
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		const own = canvas.getByRole("switch", { name: "Private conversations" });
		await expect(canvas.getAllByText("Off for the organization")).toHaveLength(2);
		await expect(shared).toBeChecked();
		await expect(own).not.toBeChecked();
		await expect(shared).toHaveAccessibleDescription(
			/An organization admin turned Mentoring off, so Hephaestus writes nothing in this workspace\. This switch keeps its value\./u,
		);
		await expect(own).toHaveAccessibleDescription(
			/An organization admin turned Mentoring off, so nobody can write with Hephaestus in private\. This switch keeps its value\./u,
		);
		// The workspace can still set its own value for the day the organization turns Mentoring on.
		await userEvent.click(own);
		await expect(args.onChange).toHaveBeenCalledWith("private", true);
	},
});

/** While one change is on its way, neither switch takes another. */
export const Saving = meta.story({
	args: { saving: "shared" },
	play: async ({ args, canvas }) => {
		const shared = canvas.getByRole("switch", { name: "Shared conversations" });
		const own = canvas.getByRole("switch", { name: "Private conversations" });
		await expect(shared).toHaveAttribute("aria-busy", "true");
		await userEvent.click(shared);
		await userEvent.click(own);
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { conversations: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Conversations" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
	},
});

/** No switch shows a value that nobody read. */
export const LoadFailed = meta.story({
	args: {
		conversations: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("We could not load the conversation settings")).toBeVisible();
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: /^Retry/u }));
		await expect(
			args.conversations.status === "error" && args.conversations.onRetry,
		).toHaveBeenCalledOnce();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { offForOrganization: true },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Off for the organization")).toHaveLength(2);
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	args: { conversations: { status: "ready", shared: true, private: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Private conversations" })).not.toBeChecked();
	},
});
