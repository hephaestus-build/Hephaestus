import preview from "#.storybook/preview";

import { StatusGallery } from "@/stories/status-gallery";
import { PRACTICE_EDITED_IN_DEFS } from "./practice-edited-in-defs";
import { PRACTICE_SYNC_STATUS_DEFS } from "./practice-sync-status-defs";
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
			<StatusGallery heading="Edited in" defs={PRACTICE_EDITED_IN_DEFS} />
			<StatusGallery heading="Practice repository sync" defs={PRACTICE_SYNC_STATUS_DEFS} />
			<StatusGallery heading="Review batch" defs={REVIEW_BATCH_STATUS_DEFS} />
		</div>
	),
	play: async ({ canvas }) => {
		canvas.getByText("On practice profiles");
		canvas.getByText("Edited in the practice repository");
		canvas.getByText("Not retired");
		canvas.getByText("Run limit reached");
	},
});
