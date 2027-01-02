import { expect, it } from "vitest";
import { feedbackQuery, feedbackSearchSchema } from "./feedback-search";

it("canonicalizes invalid URL filters", () => {
	const feedback = feedbackSearchSchema.parse({
		state: ["DELIVERED", "made-up"],
		destination: ["ON_WORK", "IN_CHAT", "CONVERSATION"],
		location: "made-up",
		from: "not-a-date",
		page: -4,
	});
	expect(feedback).toMatchObject({ state: ["DELIVERED"], destination: ["ON_WORK"] });
	expect(feedback.location).toBeUndefined();
	expect(feedback.from).toBeUndefined();
	// The lists have no pages, so a `page` in the URL is dropped.
	expect("page" in feedback).toBe(false);
	expect(feedbackSearchSchema.parse({ to: "2026-07-03" }).to).toBeUndefined();
});

it("uses an inclusive day start and exclusive next-day end", () => {
	const search = feedbackSearchSchema.parse({ from: "2026-07-01", to: "2026-07-03" });
	const query = feedbackQuery(search, 25);

	expect(query.from).toBeInstanceOf(Date);
	expect(query.from?.getDate()).toBe(1);
	expect(query.from?.getHours()).toBe(0);
	expect(query.to).toBeInstanceOf(Date);
	expect(query.to?.getDate()).toBe(4);
	expect(query.to?.getHours()).toBe(0);
});

it("sends the shared time order, and drops the ordering of the checks list", () => {
	expect(feedbackQuery(feedbackSearchSchema.parse({ order: "OLDEST" }), 25).sort).toBe("OLDEST");
	expect(feedbackSearchSchema.parse({ order: "ACTIONABILITY" }).order).toBeUndefined();
});
