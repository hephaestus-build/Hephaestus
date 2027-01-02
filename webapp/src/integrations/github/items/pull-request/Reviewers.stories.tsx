import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Distinguish a request for review from a submitted review. */
export const Default = meta.story({ render: () => <Sample ids={[202]} /> });
export const Team = meta.story({ render: () => <Sample ids={[203]} /> });
export const ReRequest = meta.story({
	render: () => <Sample ids={[292]} />,
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /to request another review from/u }),
		).toHaveAttribute("href", "https://git.harbor.example/harbor-notes/timetable/pull/324");
	},
});
export const NoReviews = meta.story({ render: () => <Sample ids={[293]} /> });
export const Review = meta.story({ render: () => <Sample ids={[19]} /> });
export const States = meta.story({ render: () => <Sample ids={[54, 55, 56, 57, 58, 59]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[202]} register="compact" />,
});
