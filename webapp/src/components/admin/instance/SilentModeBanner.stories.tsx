import { Gauge } from "lucide-react";
import preview from "#.storybook/preview";

import type { InstanceSettings } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { PageHeader } from "@/components/layout/PageHeader";
import { minutesBefore } from "@/stories/story-clock";

import { SilentModeBanner } from "./SilentModeBanner";

const engaged: InstanceSettings = {
	etag: '"0"',
	silentModeEngaged: true,
	silentModeReason: "Investigating incident #42 — bad feedback going out",
	silentModeChangedAt: minutesBefore(45),
	silentModeChangedByAccountId: 42,
};

const meta = preview.meta({
	component: SilentModeBanner,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { settings: engaged },
});

export const Engaged = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText(/silent mode is on/iu, { exact: false });
		canvas.getByText(/incident #42/iu, { exact: false });
		canvas.getByRole("link", { name: /manage/iu });
	},
});

export const WithoutMetadata = meta.story({
	args: {
		settings: { etag: '"0"', silentModeEngaged: true },
	},
});

export const AbovePageContentOnReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	args: {
		settings: {
			...engaged,
			silentModeChangedByAccountId: 42,
			silentModeReason:
				"https://status.example.invalid/incidents/delivery-suppression-investigation-without-convenient-breakpoints",
		},
	},
	render: (args) => (
		<>
			<div className="mb-6">
				<SilentModeBanner {...args} />
			</div>
			<PageHeader
				icon={<Gauge />}
				title="Instance overview"
				description="What is running, and what changed recently on this instance."
			/>
		</>
	),
});
