import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PRODUCT_FEATURES } from "./product-features";
import { ProductFeatureList } from "./ProductFeatureList";

const meta = preview.meta({
	component: ProductFeatureList,
	parameters: { layout: "padded" },
	args: { features: PRODUCT_FEATURES },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(PRODUCT_FEATURES.length);
	},
});

export const Mobile = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
