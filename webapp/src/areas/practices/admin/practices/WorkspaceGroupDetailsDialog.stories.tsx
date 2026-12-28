import { expect, fn, screen, userEvent, waitFor } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import { catalogOrigin } from "@/mocks/fixtures/practice";
import { expectSettledVisible } from "@/stories/overlay";
import { expectGenuinelyDisabled } from "@/test/controls";
import { mockGroups } from "./fixtures";

import { WorkspaceGroupDetailsDialog } from "./WorkspaceGroupDetailsDialog";

const [reviewReadyGroup] = mockGroups;
if (!reviewReadyGroup) {
	throw new Error("The shared group fixtures no longer hold a group to edit");
}

const meta = preview.meta({
	component: WorkspaceGroupDetailsDialog,
	render: renderDialog(WorkspaceGroupDetailsDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		group: null,
		open: true,
		pending: false,
		onOpenChange: fn(),
		onSubmit: fn(async () => true),
	},
	argTypes: { group: { control: false } },
});

export const Creating = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByRole("heading", { name: "Create group" }));
		await userEvent.click(screen.getByLabelText("Name"));
		await userEvent.paste("Documentation");
		await expect(screen.getByRole("button", { name: "Create group" })).toHaveAttribute(
			"data-agent-confirm",
			"Creates this practice group in this workspace.",
		);
		await userEvent.click(screen.getByRole("button", { name: "Create group" }));
		await expect(args.onSubmit).toHaveBeenCalledWith({
			name: "Documentation",
			icon: null,
			color: null,
		});
	},
});

/** The body scrolls, so it is the first tab stop; focus belongs on the field, not on the box around it. */
export const OpensOnTheName = meta.story({
	play: async () => {
		const field = await screen.findByLabelText("Name");
		await waitFor(async () => expect(field).toHaveFocus());
	},
});

/** The group row only labels where the group stands against the catalog; the dialog says what that means. */
export const FromTheCatalog = meta.story({
	args: {
		group: {
			...reviewReadyGroup,
			catalogOrigin: catalogOrigin(reviewReadyGroup.slug, "UPDATE_WAITING"),
		},
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("Catalog update waiting"));
		await expect(
			screen.getByText(/Select Reset to catalog to replace your local details/u),
		).toBeVisible();
	},
});

export const Renaming = meta.story({
	args: { group: reviewReadyGroup },
	play: async ({ args }) => {
		const field = await screen.findByLabelText("Name");
		await expectSettledVisible(field);
		await expect(screen.getByRole("heading", { name: "Edit group" })).toBeVisible();
		await userEvent.clear(field);
		await userEvent.click(field);
		await userEvent.paste("Review-ready work");
		await expect(screen.getByRole("button", { name: "Save group" })).toHaveAttribute(
			"data-agent-confirm",
			"Saves the name, icon and color of this practice group.",
		);
		await userEvent.click(screen.getByRole("button", { name: "Save group" }));
		await expect(args.onSubmit).toHaveBeenCalledWith({
			name: "Review-ready work",
			icon: reviewReadyGroup.icon ?? null,
			color: reviewReadyGroup.color ?? null,
		});
	},
});

export const UnchangedDetailsJustClose = meta.story({
	args: { group: reviewReadyGroup },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByLabelText("Name"));
		await userEvent.click(screen.getByRole("button", { name: "Save group" }));
		await expect(args.onSubmit).not.toHaveBeenCalled();
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
	},
});

export const EmptyNameCannotBeSubmitted = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByLabelText("Name"));
		await expectGenuinelyDisabled(screen.getByRole("button", { name: "Create group" }));
	},
});

export const Pending = meta.story({
	args: { pending: true },
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Creating…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const SavingAnEdit = meta.story({
	args: { group: reviewReadyGroup, pending: true },
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const ChoosingAnIcon = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByLabelText("Name"));
		await userEvent.click(screen.getByLabelText("Name"));
		await userEvent.paste("Documentation");
		await userEvent.click(
			screen.getByRole("button", { name: "Edit the icon and color for Documentation" }),
		);
		await userEvent.click(await screen.findByRole("button", { name: "Shield alert" }));
		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(screen.queryByRole("searchbox", { name: "Search icons" })).not.toBeInTheDocument(),
		);
		await userEvent.click(screen.getByRole("button", { name: "Create group" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(
			expect.objectContaining({ name: "Documentation", icon: "ShieldAlert" }),
		);
	},
});
