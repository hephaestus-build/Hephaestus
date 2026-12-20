import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { statusValues } from "@/components/common/status-def";

import { MODEL_READINESS_DEFS } from "./model-readiness-defs";
import { ModelReadinessStatus } from "./ModelReadinessStatus";

/**
 * The status cell of a model row in the instance and the workspace model tables. The server decides
 * the value for both consoles; a model that can run draws plain text, not a badge.
 */
const meta = preview.meta({
	component: ModelReadinessStatus,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { readiness: "READY" },
});

const NOT_READY = statusValues(MODEL_READINESS_DEFS);

export const Ready = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ready")).toBeVisible();
	},
});

export const EveryReasonItCannotRun = meta.story({
	render: () => (
		<div className="flex flex-wrap gap-2">
			{NOT_READY.map((readiness) => (
				<ModelReadinessStatus key={readiness} readiness={readiness} />
			))}
		</div>
	),
	play: async ({ canvas }) => {
		for (const readiness of NOT_READY) {
			await expect(canvas.getByText(MODEL_READINESS_DEFS[readiness].label)).toBeVisible();
		}
	},
});
