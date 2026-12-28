import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { orbitPeople } from "@/stories/work-and-people-story-data";
import { MemberWork } from "./MemberWork";

const meta = preview.meta({ component: MemberWork });
export const ChangesRequested = meta.story({
	args: { work: orbitPeople[0]?.work },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/requested changes/u)).toBeVisible();
	},
});
export const Quiet = meta.story({ args: { work: { open: [], hasMore: false } } });
export const NoRepositories = meta.story({ args: { work: undefined } });
