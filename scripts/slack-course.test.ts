import assert from "node:assert/strict";
import { once } from "node:events";
import { test } from "node:test";

import { recordSlack, SlackCourseModel } from "./slack-course.ts";

void test("the model opens the decision for each question and finds it again in the private conversation", () => {
	const model = new SlackCourseModel();
	function answer(content: string, name = "open", role = "user") {
		return model.answer({
			model: "stand-in",
			stream: true,
			messages: [
				{ role, content },
				...(role === "tool" ? [{ role: "user", content: "Current conversation" }] : []),
			],
			tools: [{ function: { name } }],
		}).body;
	}
	const root = JSON.stringify({
		state: "opened",
		item: "item:123",
		content: [
			{
				partType: "comment",
				partKey: "1760000000.000100",
				version: "1",
				writer: { name: "Lee" },
				content:
					"We agreed to ship the smaller package. Leave the example images out of the package.",
			},
		],
	});
	assert.match(answer("item:123 What size did we agree to ship?"), /"name":"open"/u);
	assert.throws(() => answer("No access"));
	assert.throws(() =>
		model.answer({
			model: "stand-in",
			stream: true,
			tools: [],
			messages: [
				{ role: "tool", content: root },
				{ role: "tool", content: JSON.stringify({ state: "refused" }) },
			],
		}),
	);
	assert.match(
		answer(root, "open", "tool"),
		/smaller package.*archives\/C0TURNROLL\/p1760000000000100/u,
	);
	assert.match(answer("item:123 What did we decide to leave out?"), /"name":"open"/u);
	assert.match(answer(root, "open", "tool"), /example images/u);
	assert.match(answer("Which decision did we make about the package?", "find"), /"name":"find"/u);
	assert.match(answer("item:123", "open", "tool"), /"name":"open"/u);
	assert.match(answer(root, "reply", "tool"), /smaller package/u);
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
