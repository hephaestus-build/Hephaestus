import { type ComponentProps, useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import { Button } from "@/components/ui/button";

import { DeleteWorkspaceAlertDialog } from "./DeleteWorkspaceAlertDialog";

const meta = preview.meta({
	component: DeleteWorkspaceAlertDialog,
	render: renderDialog(DeleteWorkspaceAlertDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		workspaceSlug: "acme-corp",
		deletion: { status: "ready", onConfirm: fn() },
		onOpenChange: fn(),
	},
});

function FocusStory(args: ComponentProps<typeof DeleteWorkspaceAlertDialog>) {
	const [open, setOpen] = useState(false);
	return (
		<>
			<Button onClick={() => setOpen(true)}>Open deletion dialog</Button>
			<DeleteWorkspaceAlertDialog
				{...args}
				open={open}
				onOpenChange={(next) => {
					setOpen(next);
					args.onOpenChange(next);
				}}
			/>
		</>
	);
}

export const EnterToConfirm = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		const gate = dialog.getByLabelText("Enter acme-corp to confirm");
		const submit = dialog.getByRole("button", { name: /delete workspace/iu });

		await userEvent.type(gate, "acme-corps");
		await userEvent.click(submit);
		await expect(
			args.deletion.status === "ready" && args.deletion.onConfirm,
		).not.toHaveBeenCalled();
		await waitFor(async () => expect(gate).toHaveAttribute("aria-invalid", "true"));
		await expect(gate).toHaveAccessibleDescription(/does not match/iu);
		dialog.getByText(/that does not match/iu);

		await userEvent.clear(gate);
		await userEvent.type(gate, "acme-corp");
		await userEvent.click(submit);
		await expect(args.deletion.status === "ready" && args.deletion.onConfirm).toHaveBeenCalledTimes(
			1,
		);
	},
});

/** A space copied along with the slug still matches. */
export const SpacesAroundTheSlugMatch = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		const gate = dialog.getByLabelText("Enter acme-corp to confirm");
		await userEvent.type(gate, " acme-corp ");
		await userEvent.click(dialog.getByRole("button", { name: /delete workspace/iu }));
		await expect(gate).not.toHaveAttribute("aria-invalid", "true");
		await expect(args.deletion.status === "ready" && args.deletion.onConfirm).toHaveBeenCalledTimes(
			1,
		);
	},
});

/** The dialog does not know the kind of the GitLab token, so its words are true for each kind. */
export const SaysWhatHappensToAccessTokens = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(
			dialog.getByText("workspace, team, group, repository and project settings"),
		).toBeVisible();
		await expect(
			dialog.getByText(/each GitLab access token that Hephaestus does not revoke/u),
		).toBeVisible();
		await expect(
			dialog.getByText(
				/only if it is a group or project access token that no other workspace uses\. Hephaestus revokes the Slack bot token only when no other workspace uses it\. Everything else that uses a revoked token loses access\./u,
			),
		).toBeVisible();
	},
});

export const ComplexContentStartsFocused = meta.story({
	render: (args) => <FocusStory {...args} />,
	play: async () => {
		await userEvent.click(screen.getByRole("button", { name: /open deletion dialog/iu }));
		await screen.findByRole("alertdialog");
		await waitFor(async () =>
			expect(screen.getByRole("heading", { name: /permanently delete/iu })).toHaveFocus(),
		);
	},
});

export const Deleting = meta.story({
	args: { deletion: { status: "pending" } },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByRole("button", { name: /deleting/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(dialog.getByLabelText(/to confirm/iu)).toBeDisabled();
		await userEvent.keyboard("{Escape}");
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

export const LongWorkspaceSlug = meta.story({
	args: { workspaceSlug: "averylongworkspaceslugwithoutnaturalbreakpointsthatmustwraponsmall" },
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
});
