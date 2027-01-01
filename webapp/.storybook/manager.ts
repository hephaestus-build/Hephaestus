import { addons } from "storybook/manager-api";
import { create } from "storybook/theming";

import { startCase, storyName } from "./component-name";

// oxlint-disable-next-line import/no-relative-parent-imports -- Storybook loads this configuration outside the app resolver.
import { groupLabels, productAreas, rootLabels } from "../src/stories/story-groups";

function label({ name, type, id }: { name: string; type: string; id: string }) {
	if (id === "design-system-start--docs") {
		return "How to build here";
	}
	if (id === "design-system-library--docs") {
		return "Component library";
	}
	if (type === "story") {
		return storyName(name);
	}
	if (type === "root") {
		return name === "design-system" ? "Design system" : (rootLabels[name] ?? startCase(name));
	}
	if (type === "group") {
		return (
			groupLabels[name] ??
			productAreas.find((area) => area.id === name)?.name ??
			(name.includes(" ") ? name : startCase(name))
		);
	}
	return startCase(name);
}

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
		brandUrl: "./?path=/docs/design-system-start--docs",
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
		fontBase:
			'-apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Ubuntu, Cantarell, sans-serif',
		fontCode: "ui-monospace, monospace",
	}),
	sidebar: {
		renderLabel: label,
		renderAriaLabel: label,
		collapsedRoots: Object.keys(rootLabels),
	},
});

// Each guide shows its own examples, so the sidebar does not list them a second time.
addons.register("hephaestus/guide-examples", (api) => {
	void api.setFilter("guide-examples", ({ title }) => !title.startsWith("design-system/examples/"));
});
