import { addons } from "storybook/manager-api";
import { create } from "storybook/theming";

import { startCase } from "./component-name";

const label = ({ name, type }: { name: string; type: string }): string =>
	type === "story" ? name : startCase(name);

// The manager runs outside the preview and takes only sRGB colors, so these repeat the light values of
// `src/styles/theme-tokens.css`.
const ember = "#cb3904";
const ink = "#0f0f0f";
const mutedInk = "#636567";
const border = "#e5e5e5";

addons.setConfig({
	theme: create({
		base: "light",
		brandTitle: "Hephaestus",
		brandUrl: "./?path=/docs/design-system-foundations--docs",
		brandTarget: "_self",
		colorPrimary: ember,
		colorSecondary: ember,
		appBg: "#f9f9f9",
		appHoverBg: "#f3f3f3",
		appBorderColor: border,
		textColor: ink,
		textMutedColor: mutedInk,
		barTextColor: mutedInk,
		barHoverColor: ink,
		barSelectedColor: ember,
		inputTextColor: ink,
		inputBorder: "#e1e1e1",
		buttonBorder: border,
		fontBase: "ui-sans-serif, system-ui, sans-serif",
		fontCode: "ui-monospace, monospace",
	}),
	sidebar: { renderLabel: label, renderAriaLabel: label },
});
