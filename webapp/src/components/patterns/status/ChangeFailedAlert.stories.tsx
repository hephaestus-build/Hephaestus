import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ChangeFailedAlert } from "./ChangeFailedAlert";

const meta = preview.meta({ component: ChangeFailedAlert });

/** Another tab or Hephaestus changed the text first. The list shows what is saved. */
export const ChangedElsewhere = meta.story({
	args: { error: { status: 409 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("This changed elsewhere");
	},
});

export const Failed = meta.story({
	args: { error: { status: 500 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not apply your change");
	},
});
