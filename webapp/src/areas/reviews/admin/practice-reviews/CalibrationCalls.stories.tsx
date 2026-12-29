import { type ComponentProps, useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { CalibrationCalls } from "./CalibrationCalls";
import { callJournal } from "./review-call-fixtures";

const reviewId = "review-42";
const meta = preview.meta({
	component: CalibrationCalls,
	parameters: { layout: "padded" },
	decorators: [withStandardPage],
	args: {
		open: true,
		onOpenChange: fn(),
		state: { status: "ready", journal: callJournal(reviewId) },
	},
});

function OpenCalibrationCalls(args: ComponentProps<typeof CalibrationCalls>) {
	const [open, setOpen] = useState(args.open);
	return (
		<CalibrationCalls
			{...args}
			open={open}
			onOpenChange={(next) => {
				setOpen(next);
				args.onOpenChange(next);
			}}
		/>
	);
}

export const Calls = meta.story({
	args: { open: false },
	render: (args) => <OpenCalibrationCalls {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "View review calls" });
		await expect(
			canvas.queryByRole("list", { name: "Calls inside Check the change" }),
		).not.toBeInTheDocument();
		await userEvent.click(trigger);
		await expect(args.onOpenChange).toHaveBeenCalledWith(true);
		await expect(
			await canvas.findByRole("list", { name: "Calls inside Check the change" }),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Loading review calls…");
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", journal: callJournal(reviewId, []) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No calls were recorded for this run.")).toBeVisible();
	},
});

export const Hidden = meta.story({
	args: {
		state: { status: "ready", journal: { ...callJournal(reviewId, []), contentState: "HIDDEN" } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"The calls of this review are hidden.",
		);
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: { status: 404 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"These review calls are unavailable.",
		);
	},
});
