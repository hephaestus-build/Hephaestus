import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { withStandardPage } from "@/stories/decorators";

import { AboutMissionSection } from "./AboutMissionSection";

const meta = preview.meta({
	component: AboutMissionSection,
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<PageLayout width="reading">
				<Story />
			</PageLayout>
		),
		withStandardPage,
	],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/can appear on open work when a workspace admin turns on Post on the work/u),
		).toBeVisible();
		await expect(
			canvas.getByText(
				/This is the open research question\. The study design is not published yet\./u,
			),
		).toBeVisible();
	},
});
