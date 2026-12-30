import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";

import { ResearchSetting } from "./ResearchSetting";

const meta = preview.meta({
	component: ResearchSetting,
	render: (args) => (
		<Stateful initial={args.participateInResearch}>
			{(checked, setChecked) => (
				<ResearchSetting
					{...args}
					participateInResearch={checked}
					onToggleResearch={(next) => {
						args.onToggleResearch(next);
						setChecked(next);
					}}
				/>
			)}
		</Stateful>
	),
	parameters: {
		layout: "centered",
	},
	args: {
		organization: "AET",
		onToggleResearch: fn(),
		state: { status: "ready" },
	},
});

export const Enabled = meta.story({
	args: {
		participateInResearch: true,
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Read the full text" }));
		await waitFor(async () =>
			expect(canvas.getByText(/AET, may use your data for research/u)).toBeVisible(),
		);
		await expect(canvas.getByText("If you change your mind")).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(canvas.queryByRole("dialog")).toBeNull());
		await userEvent.click(canvas.getByRole("switch", { name: "Allow research use of my data" }));
		await expect(args.onToggleResearch).toHaveBeenCalledWith(false);
		const toggle = canvas.getByRole("switch", { name: "Allow research use of my data" });
		await expect(toggle).not.toBeChecked();
		await userEvent.click(toggle);
		await expect(toggle).toBeChecked();
	},
});

export const NotParticipating = meta.story({
	args: {
		participateInResearch: false,
	},
});

export const Loading = meta.story({
	args: {
		participateInResearch: true,
		state: { status: "loading" },
	},
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("switch", { name: "Allow research use of my data" });
		await expect(toggle).toHaveAttribute("aria-disabled", "true");
		await expect(toggle).toHaveAttribute("aria-busy", "true");
	},
});

export const Pending = meta.story({
	args: {
		participateInResearch: false,
		onToggleResearch: fn(),
		pending: true,
	},
	play: async ({ args, canvas, userEvent }) => {
		const toggle = canvas.getByRole("switch", { name: "Allow research use of my data" });
		await expect(toggle).toHaveAttribute("aria-busy", "true");
		await expect(toggle).not.toHaveAttribute("aria-disabled", "true");
		toggle.focus();
		await expect(toggle).toHaveFocus();
		await userEvent.keyboard(" ");
		await userEvent.click(toggle);
		await expect(toggle).not.toBeChecked();
		await expect(toggle).toHaveFocus();
		await expect(args.onToggleResearch).not.toHaveBeenCalled();
	},
});

export const LoadFailure = meta.story({
	args: {
		participateInResearch: false,
		state: {
			status: "error",
			error: new globalThis.Error("Connection unavailable"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledOnce();
	},
});
