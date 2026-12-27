import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import { expectSettledVisible, expectDismissed } from "@/stories/overlay";

import { InstanceResearchNarrowDaysDialog } from "./InstanceResearchNarrowDaysDialog";

const meta = preview.meta({
	component: InstanceResearchNarrowDaysDialog,
	render: renderDialog(InstanceResearchNarrowDaysDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		onOpenChange: fn(),
		workspaceLabel: "Intro Course",
		reserved: {
			firstDay: new Date("2026-06-01T00:00:00Z"),
			lastDay: new Date("2026-06-07T00:00:00Z"),
		},
		onNarrow: fn(),
	},
});

/** No day becomes available without a choice and a statement about the exported datasets. */
export const NeedsAChoiceAndAStatement = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByText(/Intro Course: 1\s*–\s*7 June 2026/u));
		await userEvent.click(dialog.getByRole("button", { name: "Change days" }));
		await expect(
			dialog.getByText("Choose which days stay reserved.", { selector: "[role=alert]" }),
		).toBeVisible();
		await expect(
			dialog.getByRole("checkbox", { name: /No missing export of this workspace/u }),
		).toHaveAccessibleDescription("Confirm this before you change the days.");
		await expect(args.onNarrow).not.toHaveBeenCalled();

		await userEvent.click(dialog.getByRole("radio", { name: "No day" }));
		await userEvent.click(
			dialog.getByRole("checkbox", { name: /No missing export of this workspace/u }),
		);
		await userEvent.click(dialog.getByRole("button", { name: "Change days" }));
		await expect(args.onNarrow).toHaveBeenLastCalledWith([]);
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
	},
});

/**
 * A period without a first day says so and keeps its beginning when only the last day changes. The
 * first day of the missing export can replace it, and then it has to be complete.
 */
export const NoFirstDay = meta.story({
	args: { reserved: { lastDay: new Date("2026-06-07T00:00:00Z") } },
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByText(/Intro Course: Every day through 7 June 2026/u));
		await userEvent.click(dialog.getByRole("radio", { name: "Only the days of missing exports" }));
		const unknown = dialog.getByRole("checkbox", { name: "I do not know the first day" });
		await expect(unknown).toBeChecked();
		await userEvent.click(
			dialog.getByRole("checkbox", { name: /No missing export of this workspace/u }),
		);
		await userEvent.click(dialog.getByText("Last day (UTC)"));
		await userEvent.keyboard("06072026");
		await expect(dialog.getByText(/^These are all the reserved days/u)).toBeVisible();
		await userEvent.click(dialog.getByText("Last day (UTC)"));
		await userEvent.keyboard("12311969");
		await expect(dialog.getByText("Choose days from 1970 on.")).toBeVisible();
		await userEvent.click(dialog.getByText("Last day (UTC)"));
		await userEvent.keyboard("06022026");
		await userEvent.click(unknown);
		await userEvent.click(dialog.getByRole("button", { name: "Change days" }));
		await expect(dialog.getByText("Enter the first day as a full date.")).toBeVisible();
		await expect(args.onNarrow).not.toHaveBeenCalled();

		await userEvent.click(unknown);
		await userEvent.click(dialog.getByRole("button", { name: "Change days" }));
		await expect(args.onNarrow).toHaveBeenCalledWith([{ lastDay: "2026-06-02" }]);
		await expect(args.onNarrow).toHaveBeenCalledOnce();
		await expectDismissed("dialog");
	},
});

/** The days that stay are part of the period. A period can hold several missing exports. */
export const KeepsSomeDays = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByRole("radiogroup"));
		await userEvent.click(dialog.getByRole("radio", { name: "Only the days of missing exports" }));
		await userEvent.click(
			dialog.getByRole("checkbox", { name: /No missing export of this workspace/u }),
		);
		await userEvent.click(dialog.getByRole("button", { name: "Change days" }));
		await expect(dialog.getByText("Enter the first day as a full date.")).toBeVisible();
		await expect(dialog.getByText("Enter the last day as a full date.")).toBeVisible();

		await userEvent.click(dialog.getByText("First day (UTC)"));
		await userEvent.keyboard("06012026");
		await userEvent.click(dialog.getByText("Last day (UTC)"));
		await userEvent.keyboard("06092026");
		await userEvent.click(dialog.getByRole("button", { name: "Change days" }));
		await expect(dialog.getByText("Keep only days that are reserved now.")).toBeVisible();
		await expect(args.onNarrow).not.toHaveBeenCalled();

		await userEvent.click(dialog.getByText("Last day (UTC)"));
		await userEvent.keyboard("06072026");
		await expect(dialog.getByText(/^These are all the reserved days/u)).toBeVisible();

		await userEvent.click(dialog.getByText("Last day (UTC)"));
		await userEvent.keyboard("06022026");
		await userEvent.click(dialog.getByRole("button", { name: "Add missing export" }));
		await userEvent.click(dialog.getByRole("button", { name: "Add missing export" }));
		await userEvent.click(dialog.getByRole("button", { name: "Remove missing export 2" }));
		await expect(dialog.getByRole("button", { name: "Add missing export" })).toHaveFocus();
		const second = within(dialog.getByRole("group", { name: "Missing export 3" }));
		await userEvent.click(second.getByText("First day (UTC)"));
		await userEvent.keyboard("06052026");
		await userEvent.click(second.getByText("Last day (UTC)"));
		await userEvent.keyboard("06052026");
		await userEvent.click(dialog.getByRole("button", { name: "Change days" }));
		await expect(args.onNarrow).toHaveBeenLastCalledWith([
			{ firstDay: "2026-06-01", lastDay: "2026-06-02" },
			{ firstDay: "2026-06-05", lastDay: "2026-06-05" },
		]);
	},
});
