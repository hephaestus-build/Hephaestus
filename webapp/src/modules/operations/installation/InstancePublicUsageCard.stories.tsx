import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";

import {
	InstancePublicUsageCard,
	type InstancePublicUsageCardProps,
} from "./InstancePublicUsageCard";

const meta = preview.meta({
	component: InstancePublicUsageCard,
	parameters: { layout: "padded" },
	args: {
		state: {
			status: "ready",
			allowed: false,
			chosen: true,
			pending: false,
		},
		onAllowedChange: fn(),
		onReset: fn(),
	},
});

const SWITCH = "Publish statistics";

/** The switch keeps its own state here, so the story shows what an admin sees after each answer. */
function StatefulCard(args: InstancePublicUsageCardProps) {
	return (
		<Stateful initial={args.state.status === "ready" && args.state.allowed}>
			{(allowed, setAllowed) => (
				<InstancePublicUsageCard
					{...args}
					state={args.state.status === "ready" ? { ...args.state, allowed } : args.state}
					onAllowedChange={(next) => {
						args.onAllowedChange(next);
						setAllowed(next);
					}}
				/>
			)}
		</Stateful>
	);
}

/** Turning the page on asks first, because anyone can then read the totals. */
export const Off = meta.story({
	render: (args) => <StatefulCard {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Nobody can see the totals.")).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await expect(await screen.findByRole("alertdialog")).toHaveTextContent("without signing in");
		await expect(args.onAllowedChange).not.toHaveBeenCalled();
		await userEvent.click(screen.getByRole("button", { name: "Publish statistics" }));
		await expect(args.onAllowedChange).toHaveBeenCalledWith(true);
		await expect(canvas.getByRole("switch", { name: SWITCH })).toBeChecked();
	},
});

/** Keeping the page off at the question changes nothing. */
export const KeepItOff = meta.story({
	render: (args) => <StatefulCard {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await userEvent.click(await screen.findByRole("button", { name: "Keep it off" }));
		await expect(args.onAllowedChange).not.toHaveBeenCalled();
		await expect(canvas.getByRole("switch", { name: SWITCH })).not.toBeChecked();
	},
});

/** While no instance admin chose, the server configuration decides, so there is nothing to reset. */
export const FollowsTheConfiguration = meta.story({
	args: { state: { status: "ready", allowed: false, chosen: false, pending: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The server configuration sets this/u)).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: /Use the server configuration/u }),
		).toBeNull();
	},
});

export const Reset = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Use the server configuration" }));
		await expect(args.onReset).toHaveBeenCalledOnce();
	},
});

/**
 * While a change is saved, the switch keeps its place and focus but takes no second change, by pointer or by keyboard.
 */
export const Saving = meta.story({
	args: {
		state: {
			status: "ready",
			allowed: true,
			chosen: true,
			pending: true,
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: SWITCH });
		await userEvent.click(control);
		await userEvent.keyboard(" ");
		await expect(control).toHaveFocus();
		await expect(control).toHaveAttribute("aria-readonly", "true");
		await expect(control).toBeChecked();
		await expect(args.onAllowedChange).not.toHaveBeenCalled();
	},
});

/** Turning the page off takes effect at once, with no question. */
export const TurnOff = meta.story({
	args: {
		state: {
			status: "ready",
			allowed: true,
			chosen: true,
			pending: false,
		},
	},
	render: (args) => <StatefulCard {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await expect(args.onAllowedChange).toHaveBeenCalledWith(false);
		await expect(canvas.getByRole("switch", { name: SWITCH })).not.toBeChecked();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("switch")).toBeNull();
	},
});

export const Failed = meta.story({
	args: {
		state: { pending: false, status: "error", error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retry (Statistics setting)" })).toBeVisible();
	},
});

/** A failed refresh keeps the last setting, says so, and offers Retry. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			allowed: true,
			chosen: true,
			pending: false,
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This setting may be out of date")).toBeVisible();
		await expect(canvas.getByRole("switch", { name: SWITCH })).toBeChecked();
	},
});
