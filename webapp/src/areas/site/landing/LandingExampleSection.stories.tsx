import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { LandingExampleSection, LandingRevisionIllustration } from "./LandingExampleSection";

const meta = preview.meta({
	component: LandingExampleSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Illustration · example work and feedback")).toBeVisible();
		await expect(canvas.getAllByRole("heading", { level: 3 })).toHaveLength(4);
		await expect(
			canvas.getByText(/A practice is a way of working your team agrees on/u),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Use Hephaestus in a course/u })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /What you need/u })).toBeVisible();
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.scrollWidth).toBeLessThanOrEqual(320);
	},
});

export const SceneExport = meta.story({
	render: () => (
		<div
			data-readme-export="feedback-scene"
			className="mx-auto w-224 bg-background p-8 text-foreground"
		>
			<LandingRevisionIllustration />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You add the test")).toBeVisible();
		await expect(canvas.getByText("Looked again")).toBeVisible();
	},
});
