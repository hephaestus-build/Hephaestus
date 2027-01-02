import preview from "#.storybook/preview";
import { Typography } from "./Typography";

/** Use GitLab Sans for the interface and GitLab Mono for file paths, commits and code. */
const meta = preview.meta({
	component: Typography,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Use GitLab Sans for the interface and GitLab Mono for file paths, commits and code.",
			},
		},
	},
});
export const Default = meta.story();
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
