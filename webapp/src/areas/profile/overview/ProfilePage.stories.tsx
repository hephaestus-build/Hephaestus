import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { competencies, storyLink } from "@/domain/learning/competency-examples";
import { withStandardPage } from "@/stories/decorators";
import { noProfileFeedback, ProfileFeedback } from "@/stories/profile-page-parts";
import { expectNoPageOverflow } from "@/stories/reflow";

import { focusChoices, focusItems, goalsLink } from "./profile-examples";
import { ProfilePage } from "./ProfilePage";

const focus = {
	items: focusItems,
	choices: focusChoices,
	competencyLink: storyLink,
	goalsLink,
	onChoose: fn(),
	onWriteGoal: fn(),
	onReached: fn(),
	onRemove: fn(),
	state: { status: "ready" as const },
};

const areas = { competencies, competencyLink: storyLink, state: { status: "ready" as const } };

const meta = preview.meta({
	decorators: [withStandardPage],
	component: ProfilePage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: { feedback: <ProfileFeedback />, focus, areas },
	argTypes: {
		feedback: { control: false },
		focus: { control: false },
		areas: { control: false },
	},
});

/** Three sections, in the order in which the reader acts on them. No list of reviews: it is under Reviews. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Profile" })).toBeVisible();
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toStrictEqual(["From Hephaestus", "In focus", "Development areas"]);
		await expect(canvas.queryByText(/recent reviews|latest review/iu)).toBeNull();
	},
});

/** A first visit: each section says what comes there and how. */
export const FirstVisit = meta.story({
	args: {
		feedback: noProfileFeedback,
		focus: { ...focus, items: [] },
		areas: {
			...areas,
			competencies: competencies.map((competency) => ({ ...competency, questions: [] })),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open feedback")).toBeVisible();
		await expect(canvas.getByText("Nothing in focus yet")).toBeVisible();
		await expect(
			canvas.getByText(/No review has asked a question about your work yet/u),
		).toBeVisible();
	},
});

/** One section fails alone. The other two stay in view and in use. */
export const OneSectionFailed = meta.story({
	args: {
		areas: {
			...areas,
			competencies: [],
			state: { status: "error", pending: false, error: null, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the competencies")).toBeVisible();
		await expect(
			within(canvas.getByRole("list", { name: "Open feedback" })).getAllByRole("article"),
		).toHaveLength(2);
		await expect(canvas.getByRole("list", { name: "In focus" })).toBeVisible();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
