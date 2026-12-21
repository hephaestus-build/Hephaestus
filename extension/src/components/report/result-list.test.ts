import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { NOT_MET_ROW } from "~/components/report/fixtures";
import { ResultList } from "~/components/report/ResultList";
import type { ResultRow } from "~/shared/review-context";

function rendered(row: ResultRow): string {
	return renderToStaticMarkup(
		createElement(ResultList, {
			results: { status: "ready", data: { rows: [row], total: 1, fetchedAt: row.recordedAt } },
			onRetry: () => undefined,
		}),
	);
}

describe("the reader's own results", () => {
	it("names an outcome that this build does not know in the server's words", () => {
		const html = rendered({
			...NOT_MET_ROW,
			outcome: "PARTLY_MET",
			outcomeLabel: { code: "practice.outcome.partly-met", text: "Partly met" },
			severity: "MAJOR",
			severityLabel: { code: "practice.severity.major", text: "Serious" },
		});
		expect(html).toContain("Partly met");
		// Only a result that is not met names its severity.
		expect(html).not.toContain("Serious");
	});

	it("counts the problems of a result that is not met after the server's word, with its severity", () => {
		const html = rendered({
			...NOT_MET_ROW,
			outcomeLabel: { code: "practice.outcome.not-met", text: "Needs work" },
			severityLabel: { code: "practice.severity.major", text: "Serious" },
		});
		expect(html).toContain("Needs work · 2 problems · Serious");
	});

	it("uses the web app's words when an older server sends no label", () => {
		expect(rendered(NOT_MET_ROW)).toContain("Not met · 2 problems · Major");
	});
});
