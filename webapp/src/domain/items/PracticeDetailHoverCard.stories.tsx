import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkOptionsContext } from "@/domain/items/work-options";
import { definitionOf, mockPracticeOf } from "@/mocks/fixtures/practice";
import { kinds } from "@/stories/integrations/examples";
import { PracticeDetailHoverCard } from "./PracticeDetailHoverCard";

const definition = definitionOf();
const meta = preview.meta({
	component: PracticeDetailHoverCard,
	parameters: { layout: "centered" },
	args: {
		practice: mockPracticeOf({ id: "12", slug: "reviewable", definition }),
		children: <a href="#reviewable">{definition.name}</a>,
	},
	decorators: [
		(Story) => (
			<WorkOptionsContext value={kinds.filter((option) => option.provider === "GITLAB")}>
				<Story />
			</WorkOptionsContext>
		),
	],
});

export const WorkInThisWorkspace = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.hover(canvas.getByRole("link"));
		const kind = await screen.findByText("Merge request");
		await expect(kind.parentElement?.querySelector("svg")).toBeVisible();
	},
});
export const NoGuidance = meta.story({
	args: {
		practice: mockPracticeOf({
			id: "12",
			slug: "reviewable",
			definition: definitionOf({
				guidance: { ...definition.guidance, whyItMatters: null, whatGoodLooksLike: null },
			}),
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute("href", "#reviewable");
	},
});
