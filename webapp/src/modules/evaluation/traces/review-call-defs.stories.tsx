import preview from "#.storybook/preview";
import { StatusGallery } from "@/stories/status-gallery";
import { REVIEW_CALL_STATE_DEFS, WAITING_CALL } from "./review-call-defs";

const meta = preview.meta({ parameters: { layout: "padded" } });
export const ReviewCalls = meta.story({
	render: () => (
		<StatusGallery
			heading="Review calls"
			defs={{ WAITING: WAITING_CALL, ...REVIEW_CALL_STATE_DEFS }}
		/>
	),
	play: async ({ canvas }) => {
		canvas.getByText("Waiting");
		canvas.getByText("Stopped");
	},
});
