import { fn } from "storybook/test";
import preview from "#.storybook/preview";
import { practiceReviewTiming } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { withStandardPage } from "@/stories/decorators";
import { WorkspaceResources } from "./WorkspaceResources";

const model = {
	day: practiceReviewTiming.from,
	operation: "REVIEW",
	model: "GPT-4o mini",
	funding: "INSTANCE",
	confirmedUsd: 17.43,
	unmeasured: 0,
	inputTokens: 110_200,
	outputTokens: 19_200,
};
const usage = {
	from: practiceReviewTiming.from,
	to: practiceReviewTiming.to,
	partialHistory: false,
	models: [model],
	totals: [model],
};
const meta = preview.meta({
	component: WorkspaceResources,
	decorators: [withStandardPage],
	args: {
		timing: { status: "ready", timing: practiceReviewTiming, stale: false },
		usage: { status: "ready", usage },
	},
});
/** Open the model breakdown to inspect input and output tokens. */
export const Measured = meta.story({});
export const TwoPayers = meta.story({
	args: {
		usage: {
			status: "ready",
			usage: {
				...usage,
				totals: [model, { funding: "WORKSPACE", confirmedUsd: 0, unmeasured: 1 }],
				models: [model, { ...model, funding: "WORKSPACE", confirmedUsd: 0, unmeasured: 1 }],
			},
		},
	},
});
export const Empty = meta.story({
	args: { usage: { status: "ready", usage: { ...usage, models: [], totals: [] } } },
});
export const Loading = meta.story({
	args: { usage: { status: "loading" }, timing: { status: "loading" } },
});
export const Unavailable = meta.story({
	args: {
		usage: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});
