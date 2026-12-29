import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkCheck } from "./WorkCheck";

const meta = preview.meta({
	component: WorkCheck,
	parameters: { layout: "padded" },
	args: { work: { checks: "SUCCESS" } },
});
const states = [
	"SUCCESS",
	"PENDING",
	"FAILURE",
	"CANCELLED",
	"SKIPPED",
	"NO_PIPELINE",
	"NONE",
] as const;
export const Results = meta.story({
	render: () => (
		<div className="flex flex-wrap gap-2">
			{states.map((checks) => (
				<WorkCheck key={checks} work={{ checks }} />
			))}
		</div>
	),
});
export const NoObservation = meta.story({
	args: { work: {} },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/checks|pipeline/iu)).toBeNull();
	},
});
