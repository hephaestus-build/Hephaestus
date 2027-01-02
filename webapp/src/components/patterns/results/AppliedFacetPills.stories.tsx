import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkOptionsContext } from "@/domain/items/work-options";
import { WorkTypeLabel } from "@/domain/items/WorkTypeLabel";
import { kinds } from "@/stories/integrations/examples";
import { AppliedFacetPills, facetPills } from "./AppliedFacetPills";

const meta = preview.meta({
	component: AppliedFacetPills,
	globals: { viewport: { value: "reflow" } },
});

export const Empty = meta.story({
	args: { pills: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("group")).toBeNull();
	},
});

const onChange = fn();
export const WorkFilter = meta.story({
	args: {
		pills: facetPills(
			"Work",
			[
				{
					value: "slack.thread",
					label: "Threads",
					content: (
						<WorkOptionsContext value={kinds.filter((kind) => kind.provider === "SLACK")}>
							<WorkTypeLabel itemKind="slack.thread" label="Threads" />
						</WorkOptionsContext>
					),
				},
			],
			["slack.thread"],
			onChange,
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Threads")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear work filter (Threads)" }));
		await expect(onChange).toHaveBeenCalledWith([]);
	},
});
