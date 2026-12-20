import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { currentDefinition } from "@/areas/practices/admin/practices/practice-definition-fields";
import { listOpenedBy } from "@/test/detail-stack";

import { workspacePractices } from "./fixtures";
import { ReviewPracticeLink } from "./ReviewPracticeLink";

const thinControllers = workspacePractices.find((p) => p.slug === "thin-controllers");
if (!thinControllers) {
	throw new Error("The practice fixtures no longer cover thin-controllers");
}
const { name, guidance } = currentDefinition(thinControllers);

const meta = preview.meta({
	component: ReviewPracticeLink,
	parameters: { layout: "centered", chromatic: { viewports: [1440] } },
	tags: ["autodocs"],
	args: {
		practiceSlug: thinControllers.slug,
		practiceName: name,
		group: { slug: "code-quality", name: "Code quality", icon: null, color: null },
		practice: thinControllers,
	},
});

export const WithTheHoverCard = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.hover(canvas.getByRole("link", { name: /Thin controllers/u }));
		await screen.findByText(guidance.whyItMatters ?? "");
	},
});

export const WithoutThePracticeRecord = meta.story({
	args: { practice: undefined },
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: /Thin controllers/u });
		await expect(listOpenedBy(link)).toEqual({
			list: "results",
			search: { practiceSlug: "thin-controllers" },
		});
		await userEvent.hover(link);
		await expect(screen.queryByText(guidance.whyItMatters ?? "")).not.toBeInTheDocument();
	},
});

export const GroupIsAMarkNotAWord = meta.story({
	play: async ({ canvas }) => {
		canvas.getByTitle("Code quality");
		await expect(canvas.getByRole("link")).toHaveAccessibleName("Code quality Thin controllers");
	},
});

export const PracticeWithNoGroup = meta.story({
	args: { group: null },
	play: async ({ canvas }) => {
		await expect(canvas.queryByTitle("Code quality")).not.toBeInTheDocument();
		canvas.getByRole("link", { name: "Thin controllers" });
	},
});
