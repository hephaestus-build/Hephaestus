import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	flagReadersError,
	flagReadersLoading,
	flagSent,
	noFlagReaders,
	openFlag,
} from "@/stories/feedback-flag-states";
import { Stateful } from "@/stories/stateful";

import { FeedbackFlagAction } from "./FeedbackFlagAction";

const meta = preview.meta({
	component: FeedbackFlagAction,
	tags: ["autodocs"],
	parameters: { layout: "padded" },
	args: { ...openFlag, onSend: fn(), onOpenChange: fn(), onWithdraw: fn() },
});

export const NamedReaders = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("list", { name: "Readers" })).toHaveTextContent("Alex Reader");
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Note (optional)" }),
			"Check the version.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(args.onSend).toHaveBeenCalledWith("Check the version.", ["14", "25"]);
	},
});

export const FocusAfterSend = meta.story({
	render: (args) => (
		<Stateful<boolean> initial={false}>
			{(sent, setSent) => (
				<FeedbackFlagAction
					{...args}
					{...(sent ? flagSent : openFlag)}
					onSend={() => setSent(true)}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(canvas.getByText("Sent to Alex Reader and Morgan Reader")).toHaveFocus();
	},
});

export const ReadersLoading = meta.story({
	args: flagReadersLoading,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Send" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const ReadersError = meta.story({
	args: flagReadersError,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Try again" }));
		await expect(flagReadersError.preview.retry).toHaveBeenCalled();
	},
});

export const SendError = meta.story({
	args: { ...openFlag, error: "Your flag was not sent. Try again." },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Your flag was not sent. Try again.");
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(args.onSend).toHaveBeenCalledOnce();
	},
});

export const NoReaders = meta.story({
	args: noFlagReaders,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Send" })).toHaveAccessibleDescription(
			"No workspace admins can read this flag.",
		);
	},
});

export const Sent = meta.story({
	args: flagSent,
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Sent to Alex Reader and Morgan Reader")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw flag" }));
		await expect(args.onWithdraw).toHaveBeenCalledOnce();
	},
});

export const Withdrawn = meta.story({
	args: flagSent,
	render: (args) => (
		<Stateful initial={args.current}>
			{(current, setCurrent) => (
				<FeedbackFlagAction {...args} current={current} onWithdraw={() => setCurrent(undefined)} />
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw flag" }));
		await expect(canvas.getByRole("button", { name: "Something’s wrong" })).toHaveFocus();
		await expect(canvas.queryByText("Sent to Alex Reader and Morgan Reader")).toBeNull();
	},
});

export const Skip = meta.story({
	render: (args) => (
		<Stateful initial={args.open}>
			{(open, setOpen) => <FeedbackFlagAction {...args} open={open} onOpenChange={setOpen} />}
		</Stateful>
	),
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Skip" }));
		await expect(canvas.getByRole("button", { name: "Something’s wrong" })).toHaveFocus();
		await expect(args.onSend).not.toHaveBeenCalled();
	},
});
