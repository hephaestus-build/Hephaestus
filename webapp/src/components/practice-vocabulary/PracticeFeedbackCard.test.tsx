import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";
import { expectOnlyThePersonPresses } from "@/test/page-tools";

import { type FeedbackRatingProps, PracticeFeedbackCard } from "./PracticeFeedbackCard";

function renderCard(standing: Pick<FeedbackRatingProps, "usefulness" | "resolution"> = {}) {
	const onRate = vi.fn<NonNullable<FeedbackRatingProps["onRate"]>>();
	const onDisagree = vi.fn<NonNullable<FeedbackRatingProps["onDisagree"]>>();
	const onResolve = vi.fn<NonNullable<FeedbackRatingProps["onResolve"]>>();
	render(
		<PracticeFeedbackCard
			card={{ ...NEW_FEEDBACK_CARD, state: "open" }}
			{...standing}
			onRate={onRate}
			onDisagree={onDisagree}
			onResolve={onResolve}
		/>,
	);
	return { onRate, onDisagree, onResolve };
}

describe("PracticeFeedbackCard", () => {
	it("lets a page tool read the ratings, and leaves rating to the person", async () => {
		const { onRate, onDisagree } = renderCard({ usefulness: "HELPFUL" });

		const group = await expectOnlyThePersonPresses(
			"Rate this feedback",
			"UNHELPFUL",
			"Not helpful",
		);

		expect(group.value).toStrictEqual(["HELPFUL"]);
		expect(onRate).not.toHaveBeenCalled();
		expect(onDisagree).not.toHaveBeenCalled();
	});

	it("lets a page tool read the answer, and leaves answering to the person", async () => {
		const { onResolve } = renderCard({ resolution: "NOT_APPLICABLE" });

		const group = await expectOnlyThePersonPresses("Your answer", "ADDRESSED", "I fixed this");

		expect(group.value).toStrictEqual(["NOT_APPLICABLE"]);
		expect(onResolve).not.toHaveBeenCalled();
	});

	it("shows a rating and a disagreement pressed together", () => {
		renderCard({ usefulness: "HELPFUL", resolution: "DISAGREE" });

		expect(screen.getAllByRole("button", { pressed: true })).toStrictEqual([
			screen.getByRole("button", { name: "Disagree" }),
			screen.getByRole("button", { name: "Helpful" }),
		]);
	});

	it("keeps keyboard navigation for answers separate from ratings", async () => {
		const user = userEvent.setup();
		const { onRate, onDisagree } = renderCard();
		const helpful = screen.getByRole("button", { name: "Helpful" });
		const disagree = screen.getByRole("button", { name: "Disagree" });

		helpful.focus();
		await user.keyboard("{ArrowRight} ");
		expect(onRate).toHaveBeenCalledExactlyOnceWith("UNHELPFUL");
		await user.keyboard("{ArrowRight}");
		expect(document.activeElement).toBe(helpful);
		screen.getByRole("button", { name: "I fixed this" }).focus();
		await user.keyboard("{ArrowRight}{ArrowRight}{Enter}");
		expect(document.activeElement).toBe(disagree);
		expect(onDisagree).toHaveBeenCalledOnce();
		// Disagree opens the note and presses nothing until the reader sends it.
		expect(disagree.getAttribute("aria-pressed")).toBe("false");

		await user.tab({ shift: true });
		expect(
			screen.getByRole("group", { name: "Your answer" }).contains(document.activeElement),
		).toBe(false);
	});
});
