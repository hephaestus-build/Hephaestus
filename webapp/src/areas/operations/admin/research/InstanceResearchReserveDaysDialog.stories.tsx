import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import { expectSettledVisible } from "@/stories/overlay";

import { InstanceResearchReserveDaysDialog } from "./InstanceResearchReserveDaysDialog";

const meta = preview.meta({
	component: InstanceResearchReserveDaysDialog,
	render: renderDialog(InstanceResearchReserveDaysDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		onOpenChange: fn(),
		workspaces: [
			{ id: "2", label: "Intro Course (intro-course)" },
			{ id: "3", label: "Design Lab (design-lab)" },
		],
		onReserve: fn(),
	},
});

/** An empty day, and a day that the server would refuse, keep the dialog open and say why. */
export const NeedsCompleteDays = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByText("First day (UTC)"));
		await userEvent.click(dialog.getByRole("button", { name: "Reserve days" }));
		await expect(dialog.getByText("Enter the first day as a full date.")).toBeVisible();
		await expect(dialog.getByText("Enter the last day as a full date.")).toBeVisible();

		await userEvent.click(dialog.getByText("First day (UTC)"));
		await userEvent.keyboard("06012026");
		await userEvent.click(dialog.getByText("Last day (UTC)"));
		await userEvent.keyboard("06019026");
		await expect(dialog.queryByText("Enter the first day as a full date.")).toBeNull();
		await expect(dialog.getByText("Choose days from 1970 through tomorrow (UTC).")).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Reserve days" }));
		await expect(args.onReserve).not.toHaveBeenCalled();
	},
});

/** Without a known first day, every day through the last one is reserved. */
export const UnknownFirstDay = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByText("First day (UTC)"));
		await userEvent.click(dialog.getByRole("checkbox", { name: "I do not know the first day" }));
		await expect(dialog.queryByText("First day (UTC)")).toBeNull();
		await userEvent.click(dialog.getByText("Last day (UTC)"));
		await userEvent.keyboard("05082026");
		await userEvent.click(dialog.getByRole("button", { name: "Reserve days" }));
		await expect(dialog.getByText("Choose a workspace.")).toBeVisible();
		await expect(args.onReserve).not.toHaveBeenCalled();

		await userEvent.click(dialog.getByRole("combobox", { name: "Workspace" }));
		await userEvent.click(await screen.findByRole("option", { name: "Design Lab (design-lab)" }));
		await userEvent.click(dialog.getByRole("button", { name: "Reserve days" }));
		await expect(args.onReserve).toHaveBeenLastCalledWith({
			workspaceId: "3",
			lastDay: "2026-05-08",
		});
	},
});
