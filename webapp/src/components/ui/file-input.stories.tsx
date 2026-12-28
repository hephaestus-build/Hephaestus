import type { ComponentProps } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { FileInput, FileInputDropzone, FileInputTrigger } from "@/components/ui/file-input";
import { chooseFile, filePicker } from "@/stories/file-picker";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: FileInput,
	subcomponents: { FileInputTrigger, FileInputDropzone },
	parameters: { layout: "padded", controls: { include: ["multiple", "disabled"] } },
	args: { accept: ".svg", multiple: false, disabled: false, onValueChange: fn(), onReject: fn() },
	render: ({ multiple = false, ...args }) => {
		const prompt = multiple ? "Drop SVG files here" : "Drop an SVG here";
		return (
			<FileInput {...args} multiple={multiple}>
				{({ value }) => (
					<FileInputDropzone>
						<span className="min-w-0 wrap-anywhere">
							{value.length > 0 ? value.map((file) => file.name).join(", ") : prompt}
						</span>
						<FileInputTrigger>{multiple ? "Choose SVG files" : "Choose SVG"}</FileInputTrigger>
					</FileInputDropzone>
				)}
			</FileInput>
		);
	},
});

/** The trigger is the only tab stop. Enter requests the native picker. */
export const Default = meta.story({
	play: async ({ canvas, canvasElement, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Choose SVG" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		const requested = fn((event: Event) => event.preventDefault());
		const input = filePicker(canvasElement);
		input.addEventListener("click", requested);
		try {
			await userEvent.keyboard("{Enter}");
			await expect(requested).toHaveBeenCalledOnce();
			await expect(trigger).toHaveFocus();
		} finally {
			input.removeEventListener("click", requested);
		}
	},
});

/** Selecting another file adds it to the list. */
export const Multiple = meta.story({
	args: { multiple: true },
	play: async ({ canvas, canvasElement, args }) => {
		const first = new File(["<svg/>"], "icon.svg");
		const second = new File(["<svg/>"], "banner.svg");
		chooseFile(canvasElement, first);
		chooseFile(canvasElement, second);
		await expect(await canvas.findByText("icon.svg, banner.svg")).toBeVisible();
		await expect(args.onValueChange).toHaveBeenLastCalledWith([first, second], expect.anything());
	},
});

/** An unnamed picker can process the same file a second time. */
export const Retry = meta.story({
	args: { value: [] },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement, args }) => {
		const input = filePicker(canvasElement);
		const file = new File(["<svg/>"], "practice-before-and-after-on-a-small-screen.svg");
		chooseFile(canvasElement, file);
		await expect(input.files).toHaveLength(0);
		chooseFile(canvasElement, file);
		await expect(input.files).toHaveLength(0);
		await expect(args.onValueChange).toHaveBeenCalledTimes(2);
		await expect(args.onValueChange).toHaveBeenCalledWith(
			[file],
			expect.objectContaining({ reason: "picker" }),
		);
		await expect(canvas.getByText("Drop an SVG here")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** The caller can refuse a valid choice before it replaces the previous file. */
export const Canceled = meta.story({
	args: {
		onValueChange: fn<NonNullable<ComponentProps<typeof FileInput>["onValueChange"]>>(
			(_files, details) => details.cancel(),
		),
	},
	play: async ({ canvas, canvasElement, args }) => {
		chooseFile(canvasElement, new File(["<svg/>"], "image.svg"));
		await expect(args.onValueChange).toHaveBeenCalledOnce();
		await expect(canvas.getByText("Drop an SVG here")).toBeVisible();
	},
});

/** A refused type leaves the accepted file in place. */
export const Rejected = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement, args }) => {
		const file = new File(["<svg/>"], "practice-before-and-after-on-a-small-screen.svg");
		chooseFile(canvasElement, file);
		await expect(await canvas.findByText(file.name)).toBeVisible();
		chooseFile(canvasElement, new File(["notes"], "notes.txt"));
		await expect(args.onReject).toHaveBeenCalledWith(
			[expect.objectContaining({ reasons: ["file-type"] })],
			expect.objectContaining({ reason: "picker" }),
		);
		await expect(canvas.getByText(file.name)).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Choose SVG" })).toBeDisabled();
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
