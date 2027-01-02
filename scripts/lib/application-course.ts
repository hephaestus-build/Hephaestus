import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import type { CourseQuestion } from "../../runtime/test/course-model.ts";
import { type Person, eventually } from "../promises/server.ts";
import { provisionLlmModel } from "./e2e-llm.ts";
import { asArray, asRecord, asString, parseJson } from "./json.ts";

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
export async function configureCourse(
	owner: Person,
	place: string,
	port: number,
	example: {
		kind: "document" | "pull_request" | "design";
		event: string;
		sources: string[];
		criteria: string;
	},
) {
	await configureCourseModel(owner, place, port, ["CONVERSATION", "PRACTICE_REVIEW"]);
	// An active practice still runs with feedback off. Only the recorded practice has a model answer.
	for (const row of asArray(await owner.json("GET", `${place}/practices`), "practices")) {
		const current = asRecord(row, "practice");
		if (current.kind !== example.kind || current.state !== "ACTIVE") {
			continue;
		}
		const slug = asString(current.slug, "practice slug");
		await owner.json("PATCH", `${place}/practices/${slug}/state`, { state: "STOPPED" });
	}
	await owner.json("POST", `${place}/practices`, {
		slug: practice,
		kind: example.kind,
		groupSlug: null,
		position: null,
		definition: {
			name: "Explain the fallback",
			reviewOn: { events: [example.event], state: {} },
			appliesWhen: null,
			about: "AUTHOR",
			reads: {
				sources: example.sources.map((source) => ({
					source,
					need: "REQUIRED",
				})),
			},
			reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
			criteria: example.criteria,
			script: null,
			commentAtPlace: true,
			guidance: {
				whyItMatters: null,
				whatGoodLooksLike: null,
				goingWell: null,
				visual: null,
				guide: null,
			},
		},
	});
	await owner.change(`${place}/practice-settings`, {
		workCopyEnabled: true,
	});
	await owner.json("PATCH", `${place}/practices/${practice}/feedback-mode`, {
		feedbackMode: "AUTOMATIC",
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

export async function checkPrivateReviews(owner: Person, place: string, reviewId: string) {
	const page = `${place}/practice-profile/reviews`;
	const list = asRecord(await owner.json("GET", page), "private Reviews");
	const own = asArray(list.content, "Reviews").map((value) => asRecord(value, "Review"));
	const ids = own.map((item) => asString(asRecord(item.review, "review").id, "Review ID"));
	assert.ok(ids.includes(reviewId));
	assert.equal(new Set(ids).size, 2, "One original Review and one recheck");
	for (const id of ids) {
		const detail = asRecord(await owner.json("GET", `${page}/${id}`), "private Review");
		const check = asRecord(
			asArray(detail.checks, "checks").find(
				(value) => asRecord(value, "check").practiceSlug === practice,
			),
			"fallback check",
		);
		assert.equal(check.outcome, id === reviewId ? "NOT_MET" : "MET");
	}
}
