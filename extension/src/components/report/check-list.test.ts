import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { CheckList } from "~/components/report/CheckList";
import { NOT_MET_ROW } from "~/components/report/fixtures";
import type { CheckRow } from "~/shared/review-context";

function rendered(row: CheckRow): string {
	return renderToStaticMarkup(
		createElement(CheckList, {
			checks: {
				status: "ready",
				data: { rows: [row], hasMore: false, fetchedAt: "2026-09-26T11:00:00Z" },
			},
			onRetry: () => undefined,
		}),
	);
}

describe("the reader's own checks", () => {
	it("keeps the option label even when the question has no interpretation", () => {
		const html = rendered({ ...NOT_MET_ROW, answer: "Backend", interpretation: undefined });
		expect(html).toContain("Backend");
		expect(html).not.toContain("Not met");
	});
	it("shows a zero measurement without inventing a judgment", () => {
		const html = rendered({
			id: "count",
			question: "How many files changed?",
			status: "ANSWERED",
			value: 0,
			unit: "files",
		});
		expect(html).toContain("Files: 0");
		expect(html).not.toContain("Not met");
	});
	it("never presents an inconclusive answer as a failure", () => {
		const html = rendered({
			...NOT_MET_ROW,
			status: "INCONCLUSIVE",
			inconclusiveReason: "NOT_ENOUGH_EVIDENCE",
		});
		expect(html).toContain("There was not enough evidence to answer.");
		expect(html).not.toContain("No reason given");
		expect(html).not.toContain("Not met");
	});
});
