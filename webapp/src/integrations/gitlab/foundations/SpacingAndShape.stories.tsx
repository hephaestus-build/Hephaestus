import preview from "#.storybook/preview";
import { SpacingAndShape } from "./SpacingAndShape";

/** Use GitLab spacing, borders, corners, elevation and motion to group related work. */
const meta = preview.meta({
	component: SpacingAndShape,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Use GitLab spacing, borders, corners, elevation and motion to group related work.",
			},
		},
	},
});
export const Default = meta.story();
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
