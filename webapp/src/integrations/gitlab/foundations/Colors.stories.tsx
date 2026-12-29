import preview from "#.storybook/preview";
import { Colors } from "./Colors";

/** Compare the GitLab colors for work states, text, controls and changes on light and dark surfaces. */
const meta = preview.meta({
	component: Colors,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Compare the GitLab colors for work states, text, controls and changes on light and dark surfaces.",
			},
		},
	},
});
export const Default = meta.story();
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
