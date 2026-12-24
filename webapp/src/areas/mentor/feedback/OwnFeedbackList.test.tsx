import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import type { FeedbackResponse, OwnFeedbackRef } from "@/api/types.gen";
import {
	type FeedbackResponseControls,
	responseRequestOf,
} from "@/components/practice-vocabulary/feedback-response";
import { detailFeedback } from "@/stories/practice-detail-story-mock-data";
import { expectOnlyThePersonPresses } from "@/test/page-tools";

import { OwnFeedbackList } from "./OwnFeedbackList";

const recorded: FeedbackResponse = {
	usefulness: "HELPFUL",
	resolution: "ADDRESSED",
	comment: "Applied in the next commit.",
	createdAt: detailFeedback.deliveredAt,
};

const answered: OwnFeedbackRef = { ...detailFeedback, response: recorded };

function renderList(feedback = answered) {
	const responses = {
		write: vi.fn<FeedbackResponseControls["write"]>(async () => true),
		clear: vi.fn<FeedbackResponseControls["clear"]>(),
		responseOf: (_feedbackId: string, response: FeedbackResponse | undefined) =>
			responseRequestOf(response),
		pendingResponses: new Map(),
	} satisfies FeedbackResponseControls;
	render(<OwnFeedbackList feedback={[feedback]} responses={responses} />);
	return { feedback, responses };
}

describe("OwnFeedbackList", () => {
	it("lets a page tool read the answer, and leaves answering to the person", async () => {
		const { responses } = renderList();

		const group = await expectOnlyThePersonPresses(
			"Your response to the feedback on the work",
			"NOT_APPLICABLE",
			"Not applicable",
		);

		expect(group.value).toStrictEqual(["ADDRESSED"]);
		expect(responses.write).not.toHaveBeenCalled();
		expect(screen.queryByRole("textbox")).toBeNull();
	});

	it("writes a disagreement without a reason when the reader gives none", () => {
		const { feedback, responses } = renderList();

		fireEvent.click(screen.getByRole("button", { name: "Disagree" }));
		const comment = screen.getByRole<HTMLInputElement>("textbox", {
			name: "Why do you disagree?",
		});
		expect(comment.required).toBe(false);
		fireEvent.change(comment, { target: { value: "   " } });
		fireEvent.click(screen.getByRole("button", { name: "Send" }));

		expect(responses.write).toHaveBeenCalledExactlyOnceWith(feedback.id, recorded, {
			resolution: "DISAGREE",
			comment: undefined,
		});
	});

	it("asks to remove the comment only when the reader chooses it", () => {
		const { feedback, responses } = renderList();

		fireEvent.click(screen.getByRole("button", { name: "Disagree" }));
		fireEvent.click(screen.getByRole("checkbox", { name: "Also remove the comment from my work" }));
		fireEvent.click(screen.getByRole("button", { name: "Send" }));

		expect(responses.write).toHaveBeenCalledExactlyOnceWith(feedback.id, recorded, {
			resolution: "DISAGREE",
			comment: undefined,
			removeComment: true,
		});
	});

	it("writes a disagreement as a change of resolution and reason, by the feedback's id", () => {
		const { feedback, responses } = renderList();

		fireEvent.click(screen.getByRole("button", { name: "Disagree" }));
		fireEvent.change(screen.getByRole("textbox", { name: "Why do you disagree?" }), {
			target: { value: "  The value is derived, not chosen.  " },
		});
		fireEvent.click(screen.getByRole("button", { name: "Send" }));

		expect(responses.write).toHaveBeenCalledExactlyOnceWith(feedback.id, recorded, {
			resolution: "DISAGREE",
			comment: "The value is derived, not chosen.",
		});
	});

	it("closes a disagreement's band on Skip and keeps the answer that stands", () => {
		const { responses } = renderList();

		fireEvent.click(screen.getByRole("button", { name: "Disagree" }));
		fireEvent.click(screen.getByRole("button", { name: "Skip" }));

		expect(responses.write).not.toHaveBeenCalled();
		expect(screen.queryByRole("textbox")).toBeNull();
		expect(screen.getByRole("button", { name: "Addressed" }).getAttribute("aria-pressed")).toBe(
			"true",
		);
	});

	it("drops only the draft when the reader presses the recorded answer instead of sending", () => {
		const { feedback, responses } = renderList();
		const addressed = screen.getByRole("button", { name: "Addressed" });

		fireEvent.click(screen.getByRole("button", { name: "Disagree" }));
		expect(addressed.getAttribute("aria-pressed")).toBe("false");
		fireEvent.click(addressed);

		expect(responses.write).not.toHaveBeenCalled();
		expect(screen.queryByRole("textbox")).toBeNull();
		expect(addressed.getAttribute("aria-pressed")).toBe("true");

		// With the draft gone, the same press withdraws the answer again.
		fireEvent.click(addressed);
		expect(responses.write).toHaveBeenCalledExactlyOnceWith(feedback.id, recorded, {
			resolution: undefined,
			comment: undefined,
		});
	});

	it("withdraws a recorded resolution, comment and all, when its button is pressed again", () => {
		const { feedback, responses } = renderList();

		expect(screen.getByRole("button", { name: "Addressed" }).getAttribute("aria-pressed")).toBe(
			"true",
		);
		screen.getByText("Helpful");
		screen.getByText("Applied in the next commit.");
		fireEvent.click(screen.getByRole("button", { name: "Addressed" }));

		expect(responses.write).toHaveBeenCalledExactlyOnceWith(feedback.id, recorded, {
			resolution: undefined,
			comment: undefined,
		});
		expect(screen.queryByRole("textbox")).toBeNull();
	});

	it("clears the whole response on Clear response", () => {
		const { feedback, responses } = renderList();

		fireEvent.click(screen.getByRole("button", { name: "Clear response" }));

		expect(responses.clear).toHaveBeenCalledExactlyOnceWith(feedback.id);
		expect(responses.write).not.toHaveBeenCalled();
	});

	it("offers no Clear response while there is nothing to clear", () => {
		renderList({ ...detailFeedback });

		expect(screen.queryByRole("button", { name: "Clear response" })).toBeNull();
	});

	it("offers no response to feedback that was not delivered", () => {
		renderList({
			...detailFeedback,
			deliveredAt: undefined,
			response: undefined,
			state: "WITHHELD",
			copies: [],
		});

		expect(screen.queryByRole("group")).toBeNull();
	});

	it("allows a response to the part confirmed on the work", () => {
		renderList({ ...detailFeedback, state: "UNCONFIRMED" });

		screen.getByText("Part of this feedback appeared on the work. The rest is not confirmed yet.");
		screen.getByRole("button", { name: "Disagree" });
	});
});
