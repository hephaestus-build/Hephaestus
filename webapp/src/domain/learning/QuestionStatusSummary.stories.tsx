import { ArrowRightIcon } from "lucide-react";
import { expect, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";
import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { QuestionStatusSummary } from "./QuestionStatusSummary";

const meta = preview.meta({
	component: QuestionStatusSummary,
	parameters: { layout: "padded" },
	args: {
		label: "15 questions in 4 competencies",
		counts: { NEEDS_ATTENTION: 3, MIXED: 2, GOING_WELL: 8, NOT_ENOUGH_YET: 2 },
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const counts = canvas.getByRole("list", { name: "Questions by status" });
		// What needs attention comes first, as on the ring.
		await expect(
			within(counts)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["3Needs attention", "2Mixed", "8Going well", "2Not enough yet"]);
	},
});

/** The (i) says what each status means, so that no colour has to be guessed. */
export const ExplainsTheStatuses = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "About the statuses" }));
		const panel = await settledPopup();
		await expect(
			within(panel).getByText("Fewer than four pieces of your work have an answer", {
				exact: false,
			}),
		).toBeVisible();
	},
});

/** Across a page, with where it leads at its end. */
export const AcrossThePage = meta.story({
	args: {
		layout: "fill",
		children: (
			<InlineLink href="#competencies" tone="action">
				See all competencies
				<ArrowRightIcon aria-hidden className="size-3.5 shrink-0" />
			</InlineLink>
		),
	},
});

export const OneStatus = meta.story({
	args: { label: "2 questions", counts: { GOING_WELL: 2 } },
});

/** No question has an answer yet: a thin circle, and no count that would claim zero. */
export const NothingCounted = meta.story({
	args: { label: "No questions yet", counts: {} },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Questions by status" })).toBeNull();
	},
});

export const Loading = meta.story({ args: { loading: true } });

export const OnAPhone = meta.story({
	args: { layout: "fill" },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
