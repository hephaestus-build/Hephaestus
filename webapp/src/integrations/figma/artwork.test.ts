import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { assert, expect, it } from "vitest";
import { adapter } from "./artwork";

it("counts submissions of a FigJam board separately from its creation", () => {
	const submission = adapter.activity("SUBMITTED");
	assert.isDefined(submission);
	expect(submission).toMatchObject({
		label: "Submitted",
		noun: { one: "board submission", many: "board submissions" },
		decisive: true,
	});
	expect(renderToStaticMarkup(createElement(submission.icon))).toContain('data-icon="jam"');
	expect(adapter.activity("CREATED")).toBeUndefined();
});
