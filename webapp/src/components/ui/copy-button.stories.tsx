import { expect, screen, spyOn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { CopyButton } from "@/components/ui/copy-button";
import { deferred } from "@/test/async";

const meta = preview.meta({
	component: CopyButton,
	tags: ["autodocs"],
	parameters: { layout: "centered" },
	args: { value: "8f2c0d1e4bb8193aac541b0a7f4457716679ca93", "aria-label": "Copy commit ID" },
	render: (args) => (
		<div className="flex items-center gap-2">
			<code className="text-sm">{args.value.slice(0, 8)}</code>
			<CopyButton {...args} />
		</div>
	),
});

/** A second press cannot start a second write. Wait for the browser before confirming the copy. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const done = deferred();
		const write = spyOn(navigator.clipboard, "writeText").mockReturnValue(done.promise);
		try {
			const copy = canvas.getByRole("button", { name: "Copy commit ID" });
			await userEvent.tab();
			await userEvent.keyboard("{Enter}");
			await expect(copy).toHaveAttribute("aria-busy", "true");
			await expect(canvas.queryByText("Copied")).toBeNull();
			await userEvent.keyboard(" ");
			await expect(write).toHaveBeenCalledOnce();
			await expect(write).toHaveBeenCalledWith(args.value);
			done.resolve();
			await waitFor(async () => expect(copy).toHaveAttribute("data-copied"));
			await expect(screen.getByRole("tooltip")).toHaveTextContent("Copied");
			await expect(copy).toHaveFocus();
			await expect(copy).toHaveAccessibleName("Copy commit ID");
			await userEvent.keyboard("{Escape}");
			await waitFor(async () => expect(screen.queryByRole("tooltip")).toBeNull());
			await expect(copy).toHaveFocus();
		} finally {
			done.resolve();
			write.mockRestore();
		}
	},
});

/** The hint shows the same name that a screen reader hears, before any press. */
export const Hint = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Copy commit ID" })).toHaveFocus();
		await expect(await screen.findByRole("tooltip")).toHaveTextContent("Copy commit ID");
	},
});

/** A refusal says so in the hint and leaves the same button available for retry. */
export const Retry = meta.story({
	play: async ({ canvas, userEvent }) => {
		const write = spyOn(navigator.clipboard, "writeText")
			.mockRejectedValueOnce(new Error("Clipboard unavailable"))
			.mockResolvedValue(undefined);
		try {
			const copy = canvas.getByRole("button", { name: "Copy commit ID" });
			await userEvent.tab();
			await userEvent.keyboard("{Enter}");
			await waitFor(async () =>
				expect(screen.getByRole("tooltip")).toHaveTextContent("Could not copy. Try again."),
			);
			await expect(copy).toHaveFocus();
			await userEvent.keyboard("{Enter}");
			await waitFor(async () => expect(screen.getByRole("tooltip")).toHaveTextContent("Copied"));
			await expect(copy).toHaveFocus();
		} finally {
			write.mockRestore();
		}
	},
});

/** A disabled button keeps its place in the tab order and its hint, and copies nothing. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, userEvent }) => {
		const write = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			const copy = canvas.getByRole("button", { name: "Copy commit ID" });
			await expect(copy).toHaveAttribute("aria-disabled", "true");
			await userEvent.tab();
			await expect(copy).toHaveFocus();
			await userEvent.keyboard("{Enter}");
			await expect(write).not.toHaveBeenCalled();
		} finally {
			write.mockRestore();
		}
	},
});

export const DarkMode = meta.story({
	...Default.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
