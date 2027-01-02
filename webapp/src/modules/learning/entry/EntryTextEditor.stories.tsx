import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { chooseFile } from "@/stories/file-picker";
import { StatefulPatch } from "@/stories/stateful";

import { EntryTextEditor } from "./EntryTextEditor";
import { competencyText, practiceText } from "./manage-examples";
import { firstText } from "./what-helps";

/** The same text with its first picture only. */
const onePicture = { ...practiceText, pictures: practiceText.pictures.slice(0, 1) };
const pictureSvg = practiceText.pictures[0]?.svg ?? "";
const svgFile = (name: string) => new File([pictureSvg], name, { type: "image/svg+xml" });

const meta = preview.meta({
	component: EntryTextEditor,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
	args: { value: practiceText, onChange: fn(), view: "write", onViewChange: fn() },
	argTypes: {
		// The page and its pictures as one record: a text box per picture would let them disagree.
		value: { control: false },
	},
	render: (args) => (
		<StatefulPatch initial={{ value: args.value, view: args.view }}>
			{(state, patch) => (
				<EntryTextEditor
					{...args}
					value={state.value}
					view={state.view}
					onChange={(value) => {
						args.onChange(value);
						patch({ value });
					}}
					onViewChange={(view) => {
						args.onViewChange(view);
						patch({ view });
					}}
				/>
			)}
		</StatefulPatch>
	),
});

/** The text of a practice: its name, its summary, and its page with one picture. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Name" })).toHaveValue(practiceText.name);
		await expect(canvas.getByRole("textbox", { name: "Summary" })).toHaveValue(
			practiceText.summary,
		);
		await expect(canvas.getByText("split-order.svg")).toBeVisible();
	},
});

/** A competency without a page, and so without a picture. */
export const NoPage = meta.story({
	args: { value: competencyText },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Page" })).toHaveValue("");
		await expect(canvas.queryByRole("list", { name: "Pictures" })).toBeNull();
		await userEvent.click(canvas.getByRole("tab", { name: "Preview" }));
		await expect(canvas.getByText("Nothing to preview yet.")).toBeVisible();
	},
});

/** Preview shows the page as a member reads it, with its picture drawn where the text names it. */
export const Preview = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Preview" }));

		await expect(canvas.getByRole("heading", { name: "How to do it" })).toBeVisible();
		await expect(
			canvas.getAllByRole("img", { name: /^Three changes follow in order/u }),
		).toHaveLength(2);
	},
});

/**
 * A second file of the same name gets the next free name. Its line goes after the text that the
 * cursor was in, on a paragraph of its own.
 */
export const AddPicture = meta.story({
	args: {
		value: { ...onePicture, page: "Split the work in this order." },
	},
	play: async ({ args, canvasElement, canvas }) => {
		chooseFile(canvasElement, svgFile("Split order.svg"));

		await waitFor(async () => {
			await expect(canvas.getByRole("textbox", { name: "Page" })).toHaveValue(
				"Split the work in this order.\n\n![Describe the picture](split-order-2.svg)",
			);
		});
		await expect(canvas.getByText("split-order-2.svg")).toBeVisible();
		await expect(args.onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({
				pictures: [...onePicture.pictures, { fileName: "split-order-2.svg", svg: pictureSvg }],
			}),
		);
	},
});

/** Removing a picture takes its line out of the page. Removing the last line leaves no page. */
export const RemovePicture = meta.story({
	args: { value: { ...onePicture, page: "![Three steps in order](split-order.svg)" } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove picture split-order.svg" }));

		await expect(canvas.getByRole("textbox", { name: "Page" })).toHaveValue("");
		await expect(canvas.queryByRole("list", { name: "Pictures" })).toBeNull();
		// The button that had the focus is gone with its row: "Add picture" takes it.
		await waitFor(async () => {
			await expect(canvas.getByRole("button", { name: "Add picture" })).toHaveFocus();
		});
		await expect(args.onChange).toHaveBeenLastCalledWith({
			...practiceText,
			page: null,
			pictures: [],
		});
	},
});

/**
 * The text box stops at 12,000 characters. A picture line that would pass that limit is not written,
 * and the picture is not added.
 */
export const NoRoomForThePictureLine = meta.story({
	args: { value: { ...practiceText, page: "a".repeat(11_990), pictures: [] } },
	play: async ({ args, canvasElement, canvas }) => {
		chooseFile(canvasElement, svgFile("Split order.svg"));

		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			"The page has no room for the line of “Split order.svg”. Shorten the page, then add the picture again.",
		);
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

/** With four pictures the page is full, and the button says why it waits. */
export const FourPictures = meta.story({
	args: {
		value: {
			...practiceText,
			pictures: ["one", "two", "three", "four"].map((name) => ({
				fileName: `${name}.svg`,
				svg: pictureSvg,
			})),
		},
	},
	play: async ({ canvas }) => {
		const add = canvas.getByRole("button", { name: "Add picture" });
		await expect(add).toBeDisabled();
		await expect(add).toHaveAccessibleDescription(
			"A page shows at most 4 pictures. Remove one to add another.",
		);
	},
});

export const AddSomethingElse = meta.story({
	name: "File is not a picture",
	play: async ({ args, canvasElement, canvas }) => {
		chooseFile(canvasElement, new File(["not a picture"], "photo.png", { type: "image/png" }));

		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			"“photo.png” is not an SVG file. Choose an SVG file.",
		);
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

/** A publication that the page refused: each message stands beside its field. */
export const Refused = meta.story({
	args: {
		value: { ...competencyText, name: "", summary: "" },
		errors: {
			name: "Enter a name.",
			summary: "Enter a summary.",
			page: "Write the page. Members open it to read it.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Name" })).toHaveAccessibleDescription(
			"Enter a name.",
		);
		await expect(canvas.getByRole("textbox", { name: "Summary" })).toBeInvalid();
		await expect(canvas.getByRole("textbox", { name: "Page" })).toBeInvalid();
	},
});

/** The fields of a kind stand between the summary and the page. With the words elsewhere, there is no page. */
export const WordsElsewhere = meta.story({
	args: {
		value: { ...firstText("GUIDE", "How to stack changes"), source: "WEB" },
		withoutPage: true,
		fields: ({ id }) => <p id={`${id}-place`}>The fields of a guide</p>,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The fields of a guide")).toBeVisible();
		await expect(canvas.queryByRole("textbox", { name: "Page" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Add picture" })).toBeNull();
	},
});

const longWord = "Pneumonoultramicroscopicsilicovolcanoconiosis".repeat(4);

/** A long name, a word that cannot break, and a long file name stay inside a narrow screen. */
export const LongText = meta.story({
	args: {
		value: {
			...firstText(
				"PRACTICE",
				`Explaining the reasons for a decision so that a teammate can follow it: ${longWord}`,
			),
			summary: longWord,
			page: `## ${longWord}\n\n![A picture](${longWord.toLowerCase()}.svg)`,
			pictures: [{ fileName: `${longWord.toLowerCase()}.svg`, svg: pictureSvg }],
		},
		view: "preview",
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		const root = canvasElement.firstElementChild ?? canvasElement;
		await expect(root.scrollWidth).toBeLessThanOrEqual(root.clientWidth);
	},
});
