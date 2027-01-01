import assert from "node:assert/strict";
import { once } from "node:events";
import { test } from "node:test";

import { recordSlack, SlackCourseModel } from "./slack-course.ts";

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
	const shared = answer(root);
	assert.match(shared, /smaller package/u);
	assert.doesNotMatch(shared, /https:/u);
	assert.match(answer("item:123 What did we decide to leave out?"), /"name":"open"/u);
	assert.match(answer(root), /example images/u);
	assert.match(answer("Which decision did we make about the package?", "find"), /"name":"find"/u);
	assert.match(answer("item:123"), /"name":"open"/u);
	assert.match(answer(root, "reply"), /smaller package/u);
	model.verify();
});

void test("the recorded model only accepts a setup probe at the validation endpoint", async () => {
	const { server } = recordSlack(0);
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	try {
		const address = server.address();
		assert.ok(address !== null && typeof address !== "string");
		const probe = async (content: string) =>
			fetch(`http://127.0.0.1:${address.port}/model/v1/chat/completions`, {
				method: "POST",
				body: JSON.stringify({ model: "stand-in", messages: [{ role: "user", content }] }),
			});
		const response = await probe("Call probe.");
		assert.equal(response.status, 200);
		assert.match(await response.text(), /"name":"probe"/u);
		const rejected = await probe("Answer my question");
		assert.equal(rejected.status, 400);
	} finally {
		server.close();
	}
});
