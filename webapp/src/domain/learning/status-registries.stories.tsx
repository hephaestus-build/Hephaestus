import preview from "#.storybook/preview";

import { StatusGallery } from "@/stories/status-gallery";

import { QUESTION_CHANGE_DEFS, QUESTION_STATUS_DEFS } from "./question-status";

/**
 * The status registries of a question, each value as the badge that it renders. A new entry that
 * reuses the icon of another one becomes visible here.
 */
const meta = preview.meta({
	parameters: { layout: "padded" },
});

export const EveryRegistry = meta.story({
	render: () => (
		<div className="space-y-6">
			<StatusGallery heading="Status of a question" defs={QUESTION_STATUS_DEFS} />
			<StatusGallery heading="Change of a question" defs={QUESTION_CHANGE_DEFS} />
		</div>
	),
	play: async ({ canvas }) => {
		canvas.getByText("Not enough yet");
		canvas.getByText("Met less often");
	},
});
