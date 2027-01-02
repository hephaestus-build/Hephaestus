import preview from "#.storybook/preview";

import { StatusGallery } from "@/stories/status-gallery";
import { REVIEW_BATCH_STATUS_DEFS } from "./review-batch-status-defs";

/**
 * The statuses of a review batch, each value as the badge that it renders. A new entry that
 * reuses another entry's icon becomes visible here.
 */
const meta = preview.meta({
	parameters: { layout: "padded" },
});

export const EveryRegistry = meta.story({
	render: () => <StatusGallery heading="Review batch" defs={REVIEW_BATCH_STATUS_DEFS} />,
	play: async ({ canvas }) => {
		canvas.getByText("Awaiting confirmation");
	},
});
