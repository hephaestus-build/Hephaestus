import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { merge, pull } from "@/stories/integrations/examples";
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
export const ProviderResults = meta.story({
	render: () => (
		<div className="flex flex-wrap gap-2">
			<WorkCheck work={{ reference: pull, checks: "FAILURE" }} />
			<WorkCheck work={{ reference: merge, checks: "FAILURE" }} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Some checks were not successful")).toBeVisible();
		await expect(await canvas.findByText("Pipeline failed")).toBeVisible();
	},
});
export const NoObservation = meta.story({
	args: { work: {} },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/checks|pipeline/iu)).toBeNull();
	},
});
