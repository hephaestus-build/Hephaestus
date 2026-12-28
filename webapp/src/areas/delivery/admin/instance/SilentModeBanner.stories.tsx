import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { SilentMode } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { minutesBefore } from "@/stories/story-clock";

import { SilentModeBanner } from "./SilentModeBanner";

const engaged: SilentMode = {
	etag: '"0"',
	engaged: true,
	reason: "Investigating incident #42 — bad feedback going out",
	changedAt: minutesBefore(45),
	changedByAccountId: 42,
};

const meta = preview.meta({
	component: SilentModeBanner,
	parameters: { layout: "padded" },
	args: { silentMode: engaged, readerId: "7" },
});

export const Engaged = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText(/silent mode is on/iu, { exact: false });
		canvas.getByText(/incident #42/iu, { exact: false });
		canvas.getByText(/turned on by another instance admin/iu, { exact: false });
		await expect(canvas.getByRole("link", { name: /manage/iu })).toHaveAttribute(
			"href",
			"/admin/settings#silent-mode",
		);
	},
});

export const TurnedOnByYou = meta.story({
	args: { readerId: "42" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/turned on by you/iu)).toBeVisible();
	},
});

export const WithoutMetadata = meta.story({
	args: {
		silentMode: { etag: '"0"', engaged: true },
	},
});

export const AbovePageContentOnReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	args: {
		silentMode: {
			...engaged,
			changedByAccountId: 42,
			reason:
				"https://status.example.invalid/incidents/delivery-suppression-investigation-without-convenient-breakpoints",
		},
	},
	render: (args) => (
		<>
			<div className="mb-6">
				<SilentModeBanner {...args} />
			</div>
			<PageHeader
				title="Instance overview"
				description="What is running, and what changed recently on this instance."
			/>
		</>
	),
});
