import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { DRAFT_PROGRAM, MEMBERS, NAMESAKES, PUBLISHED_PROGRAM } from "./program-examples";
import { ProgramAudienceDialog } from "./ProgramAudienceDialog";

const meta = preview.meta({
	component: ProgramAudienceDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<ProgramAudienceDialog {...args} program={open ? args.program : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: {
		program: DRAFT_PROGRAM,
		members: { status: "ready", members: MEMBERS },
		pending: false,
		onSave: fn(),
		onClose: fn(),
	},
});

const dialog = async () => within(await screen.findByRole("dialog"));

/** The program is for everybody. Named people replace that with a choice of members. */
export const Default = meta.story({
	play: async ({ args }) => {
		const form = await dialog();
		await userEvent.click(form.getByRole("radio", { name: "Named people" }));
		await userEvent.click(form.getByRole("combobox", { name: "Members" }));
		await userEvent.click(await screen.findByRole("option", { name: /Grace Hopper/u }));
		await userEvent.keyboard("{Escape}");
		await userEvent.click(form.getByRole("button", { name: "Save people" }));
		await expect(args.onSave).toHaveBeenCalledWith("NAMED_PEOPLE", ["3"]);
	},
});

export const SameNameOnDifferentServers = meta.story({
	args: {
		members: { status: "ready", members: NAMESAKES },
		program: {
			...PUBLISHED_PROGRAM,
			people: NAMESAKES.map(({ accountId, name }) => ({ accountId, name })),
		},
	},
	play: async ({ args, userEvent: interaction }) => {
		const form = await dialog();
		const chosen = within(form.getByRole("list", { name: "Chosen people" }));
		await expect(chosen.getByText("r-ward")).toBeVisible();
		await expect(chosen.getByText("maps.example.org")).toBeVisible();
		await interaction.click(
			form.getByRole("button", { name: /Remove Robin Ward.*atlas\.example\.org/u }),
		);
		await interaction.click(form.getByRole("button", { name: "Save people" }));
		await expect(args.onSave).toHaveBeenCalledWith("NAMED_PEOPLE", ["51"]);
	},
});

/** A published program for named people needs somebody, so it cannot lose the last one. */
export const PublishedProgramNeedsSomebody = meta.story({
	args: { program: PUBLISHED_PROGRAM },
	play: async () => {
		const form = await dialog();
		await userEvent.click(form.getByRole("button", { name: "Remove Alan Turing" }));
		await userEvent.click(form.getByRole("button", { name: "Remove Grace Hopper" }));
		await expect(form.getByText(/Choose at least one person/u)).toBeVisible();
		await expect(form.getByRole("button", { name: "Save people" })).toBeDisabled();
	},
});

/** Another admin changed the program. The choice stays, and the dialog says what holds now. */
export const ChangedElsewhere = meta.story({
	args: { program: PUBLISHED_PROGRAM, changedElsewhere: true },
	play: async () => {
		const form = await dialog();
		await expect(form.getByText(/The program is for 2 named people now\./u)).toBeVisible();
	},
});

export const Refused = meta.story({
	args: {
		program: PUBLISHED_PROGRAM,
		error: { status: 400, detail: "Grace Hopper left this workspace." },
	},
});

export const Saving = meta.story({ args: { program: PUBLISHED_PROGRAM, pending: true } });

export const LoadingMembers = meta.story({
	args: { program: PUBLISHED_PROGRAM, members: { status: "loading" } },
});

export const MembersLoadFailed = meta.story({
	args: {
		program: PUBLISHED_PROGRAM,
		members: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});
