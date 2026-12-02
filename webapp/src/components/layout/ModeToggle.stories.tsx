import preview from "#.storybook/preview";

import { ModeToggle } from "./ModeToggle";

/**
 * The ModeToggle component allows users to switch between light, dark, and system
 * theme preferences. It provides a dropdown menu with theme options and displays
 * the appropriate sun/moon icon based on the current theme.
 */
const meta = preview.meta({
	component: ModeToggle,
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"A theme switcher button with dropdown options for light, dark, and system preferences.",
			},
		},
	},
	tags: ["autodocs"],
});

/**
 * Default mode toggle component with dropdown for theme selection.
 * The component requires ThemeProvider context to function properly.
 */
export const Default = meta.story();
