import preview from "#.storybook/preview";

import { StatusGallery } from "@/stories/status-gallery";
import { PRACTICE_TRIAL_STATE_DEFS } from "./practice-trial-state-defs";
import { PROFILE_VISIBILITY_DEFS } from "./profile-visibility-defs";
import { REVIEW_BATCH_STATUS_DEFS } from "./review-batch-status-defs";

/**
 * The status registries of practices, each value as the badge that it renders. A new entry that
 * reuses another entry's icon becomes visible here.
 */
const meta = preview.meta({
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

export const EveryRegistry = meta.story({
	render: () => (
		<div className="space-y-6">
			<StatusGallery heading="Practice profile visibility" defs={PROFILE_VISIBILITY_DEFS} />
			<StatusGallery heading="Practice trials" defs={PRACTICE_TRIAL_STATE_DEFS} />
			<StatusGallery heading="Review batch" defs={REVIEW_BATCH_STATUS_DEFS} />
		</div>
	),
	play: async ({ canvas }) => {
		canvas.getByText("On practice profiles");
		canvas.getByText("Tried, no answer");
		canvas.getByText("Run limit reached");
	},
});
