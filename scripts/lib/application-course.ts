import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import type { CourseQuestion } from "../../runtime/test/course-model.ts";
import { type Person, eventually } from "../promises/server.ts";
import { provisionLlmModel } from "./e2e-llm.ts";
import { asArray, asRecord, asString, parseJson } from "./json.ts";
import { reviewOnlyAgainst } from "./own-practice.ts";

export async function askCourseQuestion(owner: Person, place: string, question: CourseQuestion) {
	const submission = asRecord(
		await owner.json("POST", `${place}/conversation/turns`, {
			requestId: randomUUID(),
			text: question.text,
		}),
		"submitted question",
	);
	const id = asString(asRecord(submission.turn, "turn").id, "turn ID");
	await eventually(
		"an answer from the opened search result",
		async () => {
			const entries = asRecord(
				await owner.json("GET", `${place}/conversation/entries`),
				"conversation",
			);
			const reply = asArray(entries.content, "entries")
				.map((entry) => asRecord(entry, "entry"))
				.find((entry) => entry.kind === "ANSWER" && entry.turnId === id);
			if (!reply) {
				return;
			}
			const text = asString(reply.text, "answer");
			assert.ok(text.includes(question.answer) && text.includes(question.link));
			return true;
		},
		{ seconds: 75 },
	);
}

/** Model setup tests automatic and forced tool choice independently of the workflow runtime. */
export function courseModelProbe(raw: string) {
	const input = asRecord(parseJson(raw), "model setup");
	assert.equal(input.model, "stand-in");
	assert.deepEqual(input.messages, [{ role: "user", content: "Call probe." }]);
	const call = { name: "probe", arguments: "{}" };
	return {
		choices: [
			{
				index: 0,
				finish_reason: "tool_calls",
				message: {
					role: "assistant",
					content: null,
					tool_calls: [{ id: "probe", type: "function", function: call }],
				},
			},
		],
		usage: { prompt_tokens: 4, completion_tokens: 2, total_tokens: 6 },
	};
}

/** Turns on Reviews in the workspace and lets Hephaestus answer where everybody who can read the work can read it. */
export async function takePart(owner: Person, place: string, connection: string) {
	await owner.json("PATCH", `${place}/features`, { practicesEnabled: true });
	await setSharedConversations(owner, connection, true);
}

export async function setSharedConversations(owner: Person, connection: string, enabled: boolean) {
	const changed = asRecord(
		await owner.json("PATCH", `${connection}/conversations`, { sharedConversations: enabled }),
		"conversations of the connection",
	);
	// No higher switch may be off, or the value has no effect.
	assert.deepEqual(changed.sharedConversations, { enabled });
}

const practice = "explain-the-fallback";
export async function configureCourseModel(
	owner: Person,
	place: string,
	port: number,
	purposes: ("CONVERSATION" | "PRACTICE_REVIEW")[],
) {
	const model = await provisionLlmModel(
		async (method, path, body) => owner.json(method, path, body),
		"/admin/llm",
		{
			connection: { slug: "course", displayName: "Recorded model" },
			modelDisplayName: "Course",
			pricing: { pricingMode: "NO_CHARGE", note: "Recorded answers" },
		},
		{
			baseUrl: `http://127.0.0.1:${port}/model/v1`,
			key: "recorded-model-key",
			model: "stand-in",
			protocol: "openai-completions",
			authMode: "BEARER",
		},
	);
	await owner.json("PATCH", `/admin/llm/models/${model}`, {
		operatedBy: "PROVIDER",
		contextWindow: 128_000,
		maxOutputTokens: 8192,
	});
	for (const purpose of purposes) {
		await owner.json("PUT", `${place}/model-assignments/${purpose}?dataHandlingTier=CLOUD`, {
			instanceModelId: model,
			enabled: true,
		});
	}
	await owner.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
}
/** Only the recorded practice has a model answer, so every workflow that the workspace came with is off. */
export async function configureCourse(
	owner: Person,
	place: string,
	port: number,
	example: { itemKind: "pull_request" | "document" | "design"; event: string; page: string },
) {
	await configureCourseModel(owner, place, port, ["CONVERSATION", "PRACTICE_REVIEW"]);
	await reviewOnlyAgainst(async (method, path, body) => owner.json(method, path, body), place, [
		{
			practice: {
				key: practice,
				name: "Explain the fallback",
				summary: "The work says why it uses a fallback value.",
				page: example.page,
			},
			itemKind: example.itemKind,
			events: [example.event],
		},
	]);
	await owner.change(`${place}/practice-settings`, {
		workCopyEnabled: true,
	});
}

export async function firstReview(
	owner: Person,
	place: string,
	connectionId: string,
	title: string,
) {
	let status: string | undefined;
	try {
		return await eventually(
			"the first Review",
			async () => {
				const last = asRecord(
					await owner.json(
						"GET",
						`${place}/practices/reviews/connections/${connectionId}/last-change`,
					),
					"last change",
				);
				if (last.change == null) {
					return;
				}
				const change = asRecord(last.change, "change");
				assert.equal(change.title, title);
				const next = asString(change.reason ?? change.status, "review decision");
				if (next !== status) {
					console.info("Review decision", next);
					status = next;
				}
				if (change.reason === "WAITING") {
					return;
				}
				assert.ok(
					change.reason == null &&
						change.status !== "FAILED" &&
						change.status !== "CANCELLED" &&
						change.status !== "PARTIAL",
					JSON.stringify(change),
				);
				return change.status === "COMPLETE" ? asString(change.reviewId, "review ID") : undefined;
			},
			{ seconds: 75, pause: 750 },
		);
	} catch (error) {
		console.error("Last Review decision before the course stopped", status ?? "no change recorded");
		throw error;
	}
}

async function myReviews(owner: Person, place: string) {
	const list = asRecord(await owner.json("GET", `${place}/my-reviews`), "private Reviews");
	return asArray(list.content, "Reviews").map((value) =>
		asString(asRecord(value, "Review").reviewId, "Review ID"),
	);
}

export async function checkPrivateReviews(owner: Person, place: string, reviewId: string) {
	await checkCorrection(owner, place, reviewId, await myReviews(owner, place));
}

export async function checkDesignReviews(
	owner: Person,
	place: string,
	reviewId: string,
	itemId: string,
) {
	const list = asRecord(
		await owner.json("GET", `${place}/practices/reviews?itemId=${encodeURIComponent(itemId)}`),
		"design Reviews",
	);
	const ids = asArray(list.content, "Reviews").map((value) =>
		asString(asRecord(value, "Review").id, "Review ID"),
	);
	const own = await myReviews(owner, place);
	for (const id of ids) {
		assert.ok(!own.includes(id), "The question asks about the design and names no author");
	}
	await checkCorrection(owner, place, reviewId, ids);
}

async function checkCorrection(owner: Person, place: string, reviewId: string, ids: string[]) {
	assert.ok(ids.includes(reviewId));
	assert.equal(ids.length, 2);
	assert.equal(new Set(ids).size, 2, "One original Review and one recheck");
	for (const id of ids) {
		const detail = asRecord(
			await owner.json("GET", `${place}/practices/reviews/${id}/answers`),
			"review answers",
		);
		const criterion = asRecord(
			asArray(detail.criteria, "criteria").find(
				(value) => asRecord(value, "question").key === "follows-the-practice",
			),
			"fallback question",
		);
		const checks = asArray(criterion.checks, "answers");
		assert.equal(checks.length, 1);
		const check = asRecord(checks[0], "fallback answer");
		assert.equal(check.status, "ANSWERED");
		const option = asRecord(
			asArray(criterion.options, "options").find(
				(value) => asRecord(value, "option").key === check.optionKey,
			),
			"chosen option",
		);
		assert.equal(option.interpretation, id === reviewId ? "NOT_MET" : "MET");
	}
}
