import assert from "node:assert/strict";
import { test } from "node:test";

import { SlackCourseModel } from "./slack-course.ts";

void test("the model opens the decision for each question and finds it again in the personal conversation", () => {
	const model = new SlackCourseModel();
	function answer(content: string, name = "open") {
		return model.answer({
			model: "stand-in",
			stream: true,
			messages: [{ role: "user", content }],
			tools: [{ function: { name } }],
		}).body;
	}
	const root = JSON.stringify({
		state: "opened",
		item: "item:123",
		content: [
			{
				place: "1760000000.000100",
				byline: { name: "Lee", version: "1" },
				content:
					"We agreed to ship the smaller package. Leave the example images out of the package.",
			},
		],
	});
	assert.match(answer("item:123 What size did we agree to ship?"), /"name":"open"/u);
	assert.throws(() => answer("No access"));
	assert.throws(() => answer(`${root}\n${JSON.stringify({ state: "refused" })}`));
	assert.match(answer(root), /smaller package.*archives\/C0TURNROLL\/p1760000000000100/u);
	assert.match(answer("item:123 What did we decide to leave out?"), /"name":"open"/u);
	assert.match(answer(root), /example images/u);
	assert.match(answer("Which decision did we make about the package?", "find"), /"name":"find"/u);
	assert.match(answer("item:123"), /"name":"open"/u);
	assert.match(answer(root, "reply"), /smaller package/u);
	model.verify();
});
