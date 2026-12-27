import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { chooseFile } from "@/stories/file-picker";

import { bundledGuidance } from "@/stories/practice-guidance-story-mock-data";
import { StatefulPatch } from "@/stories/stateful";
import { deferred, nextFrame } from "@/test/async";

import { NO_GUIDE } from "./practice-guidance-draft";
import { PracticeGuideEditor } from "./PracticeGuideEditor";

const figureSvg = bundledGuidance.guide.figures["split-order"];

const meta = preview.meta({
	component: PracticeGuideEditor,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
	args: { value: NO_GUIDE, onChange: fn(), view: "write", onViewChange: fn() },
	argTypes: {
		// Markdown and its figures as one record: a text box per figure would let them disagree.
		value: { control: false },
	},
	render: (args) => (
		<StatefulPatch initial={{ value: args.value, view: args.view }}>
			{(state, patch) => (
				<PracticeGuideEditor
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

/** No guide yet, so there is nothing to remove. */
export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Guide text" })).toHaveValue("");
		await expect(canvas.queryByRole("button", { name: "Remove guide" })).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Figures" })).toBeNull();
		// The rules for figures and the guide templates live in the admin guide.
		await expect(
			canvas.getByRole("link", { name: "Write a guide and its figures (opens in a new tab)" }),
		).toHaveAttribute("href", expect.stringMatching(/\/user\/practices#add-a-guide$/u));
	},
});

/** The bundled guide and its one figure. */
export const WithGuide = meta.story({
	args: { value: bundledGuidance.guide },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("figures/split-order.svg")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Remove guide" })).toBeVisible();
	},
});

/** Preview shows the guide as a developer reads it in the Guide tab, with its figure drawn bare. */
export const Preview = meta.story({
	args: { value: bundledGuidance.guide },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Preview" }));

		await expect(canvas.getByRole("heading", { name: "How to do it" })).toBeVisible();
		await expect(
			canvas.getAllByRole("img", { name: /^Three changes follow in order/u }),
		).toHaveLength(2);
	},
});

/**
 * A second file of the same name gets the next free name, and its line goes after the text the
 * cursor was in, on a paragraph of its own.
 */
export const AddFigure = meta.story({
	args: {
		value: { markdown: "Split the work in this order.", figures: { "split-order": figureSvg } },
	},
	play: async ({ canvasElement, canvas }) => {
		const file = new File([figureSvg], "Split order.svg", { type: "image/svg+xml" });
		chooseFile(canvasElement, file);

		await waitFor(async () => {
			await expect(canvas.getByRole("textbox", { name: "Guide text" })).toHaveValue(
				"Split the work in this order.\n\n![Describe the figure](figures/split-order-2.svg)",
			);
		});
		await expect(canvas.getByText("figures/split-order-2.svg")).toBeVisible();
	},
});

export const AddSomethingElse = meta.story({
	name: "File is not a figure",
	play: async ({ args, canvasElement, canvas }) => {
		chooseFile(canvasElement, new File(["not a picture"], "photo.png", { type: "image/png" }));

		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			"“photo.png” is not an SVG file. Choose an SVG file.",
		);
		await expect(canvas.getByRole("button", { name: "Add figure" })).toHaveAccessibleDescription(
			/“photo\.png” is not an SVG file\. Choose an SVG file\.$/u,
		);
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

/**
 * The caret moved to the end of the first paragraph without typing, then focus left the text: the
 * figure still goes at the caret, not at the end of the guide.
 */
export const AddFigureAtTheCaret = meta.story({
	args: {
		value: {
			markdown: "Split the work in this order.\n\nThen review each part.",
			figures: { "split-order": figureSvg },
		},
	},
	play: async ({ canvasElement, canvas }) => {
		const text = canvas.getByRole<HTMLTextAreaElement>("textbox", { name: "Guide text" });
		await userEvent.click(text);
		// A click there: user-event's End moves to the end of the whole text, not of the line.
		const end = "Split the work in this order.".length;
		text.setSelectionRange(end, end);
		await userEvent.tab();
		await expect(text).not.toHaveFocus();

		const file = new File([figureSvg], "Split order.svg", { type: "image/svg+xml" });
		chooseFile(canvasElement, file);

		await waitFor(async () => {
			await expect(text).toHaveValue(
				"Split the work in this order.\n\n![Describe the figure](figures/split-order-2.svg)\n\nThen review each part.",
			);
		});
	},
});

/** Text typed while a figure is still being read stays, and the figure goes to the cursor. */
export const WriteDuringUpload = meta.story({
	play: async ({ canvasElement, canvas }) => {
		const result = deferred<string>();
		const file = new File([figureSvg], "Split order.svg", { type: "image/svg+xml" });
		file.text = async () => result.promise;
		chooseFile(canvasElement, file);
		const text = canvas.getByRole("textbox", { name: "Guide text" });
		await userEvent.type(text, "Split the work.");
		result.resolve(figureSvg);
		await waitFor(async () =>
			expect(text).toHaveValue(
				"Split the work.\n\n![Describe the figure](figures/split-order.svg)",
			),
		);
		await expect(canvas.getByRole("button", { name: "Remove figure split-order" })).toBeVisible();
	},
});

/** A figure that is still being read does not bring back a guide that the author removed. */
export const RemoveGuideDuringUpload = meta.story({
	args: { value: bundledGuidance.guide },
	play: async ({ canvasElement, canvas }) => {
		const result = deferred<string>();
		const file = new File([figureSvg], "late.svg", { type: "image/svg+xml" });
		const read = fn(async () => result.promise);
		file.text = read;
		chooseFile(canvasElement, file);
		await waitFor(async () => expect(read).toHaveBeenCalledOnce());
		await userEvent.click(canvas.getByRole("button", { name: "Remove guide" }));
		result.resolve(figureSvg);
		await nextFrame();
		await expect(canvas.getByRole("textbox", { name: "Guide text" })).toHaveValue("");
		await expect(canvas.queryByRole("list", { name: "Figures" })).toBeNull();
	},
});

/** Removing a figure takes the lines that show it out of the text too. */
export const RemoveFigure = meta.story({
	args: { value: bundledGuidance.guide },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove figure split-order" }));

		const text = canvas.getByRole<HTMLTextAreaElement>("textbox", { name: "Guide text" });
		await expect(text.value).not.toContain("figures/split-order.svg");
		await expect(text.value).toContain("## How to do it");
		await expect(canvas.queryByRole("list", { name: "Figures" })).toBeNull();
	},
});

export const RemoveGuide = meta.story({
	args: { value: bundledGuidance.guide },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove guide" }));

		await expect(canvas.getByRole("textbox", { name: "Guide text" })).toHaveValue("");
		await expect(canvas.queryByRole("list", { name: "Figures" })).toBeNull();
	},
});

/** At four figures the guide is full, and the editor says what to do about it. */
export const FullOfFigures = meta.story({
	args: {
		value: {
			markdown: ["one", "two", "three", "four"]
				.map((name) => `![Figure ${name}](figures/${name}.svg)`)
				.join("\n\n"),
			figures: { one: figureSvg, two: figureSvg, three: figureSvg, four: figureSvg },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Add figure" })).toBeDisabled();
		await expect(
			canvas.getByText("A guide shows at most 4 figures. Remove one to add another."),
		).toBeVisible();
	},
});

/** A refused save names the problem beside the text. */
export const WithError = meta.story({
	args: {
		value: { markdown: "", figures: { "split-order": figureSvg } },
		error: "Write the guide, or remove it.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Guide text" })).toHaveAccessibleDescription(
			/Write the guide, or remove it\./u,
		);
	},
});

/** A CommonMark reference image can be removed without rewriting the guide's code example. */
export const ReferenceFigure = meta.story({
	args: {
		value: {
			markdown:
				"Keep `a  b` unchanged.\n\n![Three changes][order]\n\n[order]: figures/split-order.svg",
			figures: { "split-order": figureSvg },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Three changes" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Remove figure split-order" })).toBeEnabled();
	},
});
