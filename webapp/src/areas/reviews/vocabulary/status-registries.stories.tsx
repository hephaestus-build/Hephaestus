import preview from "#.storybook/preview";

import { StatusGallery } from "@/stories/status-gallery";
import { DELIVERY_STATE_DEFS } from "./delivery-state-defs";
import { REVIEW_CALL_STATE_DEFS, WAITING_CALL } from "./review-call-defs";
import { WITHHOLDING_FAMILY_DEFS } from "./withholding-defs";

/**
 * The status registries of reviews, each value as the badge that it renders. A new entry that
 * reuses another entry's icon becomes visible here.
 */
const meta = preview.meta({
	parameters: { layout: "padded" },
});

export const EveryRegistry = meta.story({
	render: () => (
		<div className="space-y-6">
			<StatusGallery heading="Delivery" defs={DELIVERY_STATE_DEFS} />
			<StatusGallery heading="Why withheld" defs={WITHHOLDING_FAMILY_DEFS} />
			<StatusGallery
				heading="Review calls"
				defs={{ WAITING: WAITING_CALL, ...REVIEW_CALL_STATE_DEFS }}
			/>
		</div>
	),
	play: async ({ canvas }) => {
		// The bare stored state, which is what this gallery shows: the per-lane refinements of it are
		// `deliveryOutcome`'s job and appear on a row, never in the registry.
		canvas.getByText("Ready");
		canvas.getByText("Withheld");
		canvas.getByText("The work moved on");
		canvas.getByText("Result out of date");
		canvas.getByText("Waiting");
		canvas.getByText("Stopped");
	},
});
