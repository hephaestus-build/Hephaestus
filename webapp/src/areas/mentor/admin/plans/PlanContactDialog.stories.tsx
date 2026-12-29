import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { DRAFT_PLAN, MEMBERS, NAMESAKES, PUBLISHED_PLAN } from "./fixtures";
import { PlanContactDialog } from "./PlanContactDialog";

const WITH_CONTACT = { ...PUBLISHED_PLAN, contact: { accountId: "3", name: "Grace Hopper" } };

const meta = preview.meta({
	parameters: { docs: isolatedDocs },
	component: PlanContactDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<PlanContactDialog {...args} plan={open ? args.plan : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	args: {
		plan: DRAFT_PLAN,
		members: { status: "ready", members: MEMBERS },
		pending: false,
		onSave: fn(),
		onClose: fn(),
	},
});

const dialog = async () => within(await screen.findByRole("dialog"));

/** The plan names nobody yet. A member who never signed in cannot see that they are named, so they are not a choice. */
export const Default = meta.story({
	play: async ({ args }) => {
		const form = await dialog();
		await userEvent.click(form.getByRole("combobox", { name: "Person to ask" }));
		await expect(await screen.findByRole("option", { name: /Ada Lovelace/u })).toBeVisible();
		await expect(screen.queryByRole("option", { name: /Katherine Johnson/u })).toBeNull();
		await userEvent.click(screen.getByRole("option", { name: /Grace Hopper/u }));
		await userEvent.click(form.getByRole("button", { name: "Save person" }));
		await expect(args.onSave).toHaveBeenCalledWith("3");
	},
});

export const SameNameOnDifferentServers = meta.story({
	args: { members: { status: "ready", members: NAMESAKES } },
	play: async ({ args, userEvent: interaction }) => {
		const form = await dialog();
		await interaction.click(form.getByRole("combobox", { name: "Person to ask" }));
		await interaction.click(
			await screen.findByRole("option", { name: /Robin Ward.*atlas\.example\.org/u }),
		);
		await expect(form.getByRole("combobox", { name: "Person to ask" })).toHaveTextContent(
			"atlas.example.org",
		);
		await interaction.click(form.getByRole("button", { name: "Save person" }));
		await expect(args.onSave).toHaveBeenCalledWith("52");
	},
});

export const RemovesThePerson = meta.story({
	args: { plan: WITH_CONTACT },
	play: async ({ args }) => {
		const form = await dialog();
		const choice = form.getByRole("combobox", { name: "Person to ask" });
		await expect(choice).toHaveTextContent("Grace Hopper");
		await userEvent.click(choice);
		await userEvent.click(await screen.findByRole("option", { name: "Nobody" }));
		await userEvent.click(form.getByRole("button", { name: "Save person" }));
		await expect(args.onSave).toHaveBeenCalledWith(null);
	},
});

/** The person took their name off, or another admin chose somebody. The choice stays, and the dialog says what holds now. */
export const ChangedElsewhere = meta.story({
	args: { plan: PUBLISHED_PLAN, changedElsewhere: true },
	play: async () => {
		const form = await dialog();
		await expect(form.getByText(/The plan names nobody to ask now\./u)).toBeVisible();
	},
});

export const Refused = meta.story({
	args: {
		plan: WITH_CONTACT,
		error: {
			status: 400,
			detail: "Choose a member of this workspace who has signed in to Hephaestus.",
		},
	},
});

export const Saving = meta.story({ args: { plan: WITH_CONTACT, pending: true } });

export const LoadingMembers = meta.story({ args: { members: { status: "loading" } } });

export const MembersLoadFailed = meta.story({
	args: {
		members: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});
