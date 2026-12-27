import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { chooseFile } from "@/stories/file-picker";
import { deferred, nextFrame } from "@/test/async";

import { bundledGuidance, unthemedVisual } from "@/stories/practice-guidance-story-mock-data";
import { Stateful } from "@/stories/stateful";

import { NO_VISUAL } from "./practice-guidance-draft";
import { PracticeVisualEditor } from "./PracticeVisualEditor";

/** The ground each theme preview paints, so a story can tell the two themes apart. */
function groundOf(figure: HTMLElement | null): string {
	if (!figure) {
		throw new Error("The preview has no figure for this theme");
	}
	return getComputedStyle(figure).backgroundColor;
}

const meta = preview.meta({
	component: PracticeVisualEditor,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
	args: { value: NO_VISUAL, onChange: fn() },
	argTypes: {
		// Markup and its description as one record: the story holds it so the editor can change it.
		value: { control: false },
	},
	render: (args) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<PracticeVisualEditor
					{...args}
					value={value}
					onChange={(next) => {
						args.onChange(next);
						setValue(next);
					}}
				/>
			)}
		</Stateful>
	),
	tags: ["autodocs"],
});

/** A practice with no visual asks for no description and shows no preview until markup arrives. */
export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Upload SVG" })).toBeVisible();
		await expect(canvas.queryByRole("textbox", { name: /Description/u })).toBeNull();
		await expect(canvas.queryByRole("region", { name: "Preview" })).toBeNull();
	},
});

/** The bundled picture, previewed on the light and the dark ground side by side. */
export const WithVisual = meta.story({
	args: { value: bundledGuidance.visual },
	play: async ({ canvas }) => {
		const light = canvas.getByRole("figure", { name: "Light theme" });
		const dark = canvas.getByRole("figure", { name: "Dark theme" });
		await expect(canvas.getAllByRole("img", { name: bundledGuidance.visual.alt })).toHaveLength(2);
		await expect(groundOf(light)).not.toBe(groundOf(dark));
	},
});

/** The same previews on a dark page: the light one still paints the light ground. */
export const WithVisualOnADarkPage = meta.story({
	...WithVisual.input,
	globals: { theme: "dark" },
});

export const UploadAnSvg = meta.story({
	play: async ({ canvasElement, canvas }) => {
		const file = new File([unthemedVisual.svg], "before-after.svg", { type: "image/svg+xml" });
		chooseFile(canvasElement, file);

		await waitFor(async () => {
			await expect(canvas.getByRole("textbox", { name: "SVG markup" })).toHaveValue(
				unthemedVisual.svg,
			);
		});
		await expect(canvas.getByRole("textbox", { name: "Description *" })).toBeRequired();
		await expect(canvas.getByRole("region", { name: "Preview" })).toBeVisible();
	},
});

export const UploadSomethingElse = meta.story({
	play: async ({ canvasElement, canvas }) => {
		const file = new File(["not a picture"], "photo.png", { type: "image/png" });
		chooseFile(canvasElement, file);

		await expect(
			await canvas.findByText("“photo.png” is not an SVG file. Choose an SVG file."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Upload SVG" })).toHaveAccessibleDescription(
			"“photo.png” is not an SVG file. Choose an SVG file.",
		);
		await expect(canvas.getByRole("textbox", { name: "SVG markup" })).toHaveValue("");
	},
});

/** Remove takes the picture and its description away, back to text mode. */
export const Remove = meta.story({
	args: { value: bundledGuidance.visual },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove visual" }));

		await expect(canvas.queryByRole("region", { name: "Preview" })).toBeNull();
		await expect(canvas.getByRole("textbox", { name: "SVG markup" })).toHaveValue("");
	},
});

/** A refused save names the missing description beside it. */
export const MissingDescription = meta.story({
	args: {
		value: { svg: bundledGuidance.visual.svg, alt: "" },
		altError: "Describe what the visual shows.",
	},
	play: async ({ canvas }) => {
		const description = canvas.getByRole("textbox", { name: "Description *" });
		await expect(description).toHaveAttribute("aria-invalid", "true");
		await expect(description).toHaveAccessibleDescription(/Describe what the visual shows\./u);
	},
});

/** A description typed while a file is still being read stays, and the file still arrives. */
export const DescribeDuringUpload = meta.story({
	args: { value: { svg: "<svg/>", alt: "" } },
	play: async ({ canvasElement, canvas }) => {
		const result = deferred<string>();
		const file = new File(["new"], "new.svg", { type: "image/svg+xml" });
		file.text = async () => result.promise;
		chooseFile(canvasElement, file);
		const description = canvas.getByRole("textbox", { name: /Description/u });
		await userEvent.type(description, "Two small changes");
		result.resolve(unthemedVisual.svg);
		await waitFor(async () =>
			expect(canvas.getByRole("textbox", { name: "SVG markup" })).toHaveValue(unthemedVisual.svg),
		);
		await expect(description).toHaveValue("Two small changes");
	},
});

/** Typing while a file is still being read keeps the author's more recent markup. */
export const EditDuringUpload = meta.story({
	play: async ({ canvasElement, canvas }) => {
		const result = deferred<string>();
		const file = new File(["old"], "old.svg", { type: "image/svg+xml" });
		const read = fn(async () => result.promise);
		file.text = read;
		chooseFile(canvasElement, file);
		await waitFor(async () => expect(read).toHaveBeenCalledOnce());
		const markup = canvas.getByRole("textbox", { name: "SVG markup" });
		await userEvent.type(markup, "<svg/>");
		result.resolve(unthemedVisual.svg);
		await nextFrame();
		await expect(markup).toHaveValue("<svg/>");
	},
});

/** Markup that was changed and put back during the read still counts as the author's own. */
export const UndoDuringUpload = meta.story({
	args: { value: { svg: "<svg/>", alt: "" } },
	play: async ({ canvasElement, canvas }) => {
		const result = deferred<string>();
		const file = new File(["new"], "new.svg", { type: "image/svg+xml" });
		const read = fn(async () => result.promise);
		file.text = read;
		chooseFile(canvasElement, file);
		await waitFor(async () => expect(read).toHaveBeenCalledOnce());
		const markup = canvas.getByRole("textbox", { name: "SVG markup" });
		await userEvent.type(markup, "x{Backspace}");
		await expect(markup).toHaveValue("<svg/>");
		result.resolve(unthemedVisual.svg);
		await nextFrame();
		await expect(markup).toHaveValue("<svg/>");
	},
});

/** A file that is still being read does not bring back a visual that the author removed. */
export const RemoveDuringUpload = meta.story({
	args: { value: bundledGuidance.visual },
	play: async ({ canvasElement, canvas }) => {
		const result = deferred<string>();
		const file = new File(["late"], "late.svg", { type: "image/svg+xml" });
		const read = fn(async () => result.promise);
		file.text = read;
		chooseFile(canvasElement, file);
		await waitFor(async () => expect(read).toHaveBeenCalledOnce());
		await userEvent.click(canvas.getByRole("button", { name: "Remove visual" }));
		result.resolve(unthemedVisual.svg);
		await nextFrame();
		await expect(canvas.getByRole("textbox", { name: "SVG markup" })).toHaveValue("");
	},
});
