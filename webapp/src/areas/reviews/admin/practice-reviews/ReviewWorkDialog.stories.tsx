import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { expectSettledVisible } from "@/stories/overlay";
import { ReviewWorkDialog } from "./ReviewWorkDialog";

const items = [
	{
		kind: "docs.document",
		id: "42",
		label: "Operations",
		title: "Retry policy",
		provider: "OUTLINE",
	},
	{
		kind: "docs.document",
		id: "52",
		label: "Onboarding",
		title: "Install the client",
		provider: "OUTLINE",
	},
];
const meta = preview.meta({
	component: ReviewWorkDialog,
	parameters: { docs: isolatedDocs },
	args: {
		kinds: [
			{ value: "docs.document", label: "Outline · documents" },
			{ value: "chat.thread", label: "Slack · threads" },
		],
		kind: "docs.document",
		page: 0,
		state: { status: "ready", items, pages: 2 },
		onRequest: fn(),
		onClose: fn(),
		onChange: fn(),
	},
});
export const Default = meta.story({
	play: async ({ userEvent, args }) => {
		const dialog = await screen.findByRole("dialog", { name: "Choose a work item" });
		await expectSettledVisible(dialog);
		const view = within(dialog);
		const submit = view.getByRole("button", { name: "Request review" });
		await expect(submit).toBeDisabled();
		await userEvent.click(view.getByRole("radio", { name: /Retry policy/u }));
		await userEvent.click(view.getByRole("button", { name: "Next" }));
		await expect(args.onChange).toHaveBeenCalledWith("docs.document", 1);
		await expect(submit).toBeDisabled();
		await userEvent.click(view.getByRole("radio", { name: /Install the client/u }));
		await userEvent.click(submit);
		await expect(args.onRequest).toHaveBeenCalledWith("52");
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Empty = meta.story({ args: { state: { status: "ready", items: [], pages: 0 } } });
export const ErrorState = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
});
