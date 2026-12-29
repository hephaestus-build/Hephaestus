import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { DRAFT_PLAN, MEMBERS, PUBLISHED_PLAN } from "./fixtures";
import { PlanAudienceDialog } from "./PlanAudienceDialog";

const meta = preview.meta({
	component: PlanAudienceDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<PlanAudienceDialog {...args} plan={open ? args.plan : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: {
		plan: DRAFT_PLAN,
		members: { status: "ready", members: MEMBERS },
		pending: false,
		onSave: fn(),
		onClose: fn(),
	},
});

const dialog = async () => within(await screen.findByRole("dialog"));

/** The plan is for everybody. Selected members replace that with a choice of members. */
export const Default = meta.story({
	play: async ({ args }) => {
		const form = await dialog();
		await userEvent.click(form.getByRole("radio", { name: "Selected members" }));
		await userEvent.click(form.getByRole("combobox", { name: "Members" }));
		await userEvent.click(await screen.findByRole("option", { name: /Grace Hopper/u }));
		await userEvent.keyboard("{Escape}");
		await userEvent.click(form.getByRole("button", { name: "Save audience" }));
		await expect(args.onSave).toHaveBeenCalledWith("NAMED_PEOPLE", ["3"]);
	},
});

/** A published plan for named people needs somebody, so it cannot lose the last one. */
export const PublishedPlanNeedsSomebody = meta.story({
	args: { plan: PUBLISHED_PLAN },
	play: async () => {
		const form = await dialog();
		await userEvent.click(form.getByRole("button", { name: "Remove Alan Turing" }));
		await userEvent.click(form.getByRole("button", { name: "Remove Grace Hopper" }));
		await expect(form.getByText(/Choose at least one person/u)).toBeVisible();
		await expect(form.getByRole("button", { name: "Save audience" })).toBeDisabled();
	},
});

/** Another admin changed the plan. The choice stays, and the dialog says what holds now. */
export const ChangedElsewhere = meta.story({
	args: { plan: PUBLISHED_PLAN, changedElsewhere: true },
	play: async () => {
		const form = await dialog();
		await expect(form.getByText(/The plan now applies to 2 members\./u)).toBeVisible();
	},
});

export const Refused = meta.story({
	args: {
		plan: PUBLISHED_PLAN,
		error: { status: 400, detail: "Grace Hopper left this workspace." },
	},
});

export const Saving = meta.story({ args: { plan: PUBLISHED_PLAN, pending: true } });

export const LoadingMembers = meta.story({
	args: { plan: PUBLISHED_PLAN, members: { status: "loading" } },
});

export const MembersLoadFailed = meta.story({
	args: {
		plan: PUBLISHED_PLAN,
		members: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});
