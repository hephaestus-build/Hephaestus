import assert from "node:assert/strict";
import reviewComments from "../../runtime/src/reviews/workflows/catalog/criteria/review-comments.ts";
import { type Person, eventually } from "../promises/server.ts";
import { asArray, asRecord, asString } from "./json.ts";

const workflow = "review-comments";
const { criteria } = reviewComments;
const reasoned =
	"An import sends 40 records at once, so a limit of ten drops 30 of them. Raise it to 100.";
const bare = "Fix this.";

interface Change {
	/** A comment of the reviewer on the only changed line. */
	comment: (text: string) => Promise<void>;
	push: () => Promise<void>;
}

/** The shipped practices judge one submitted review. These copies judge the whole change at each push. */
async function practices(owner: Person, place: string) {
	for (const { basis } of criteria) {
		const [{ practice: shipped }] = basis;
		const { currentVersion } = asRecord(
			await owner.json("GET", `${place}/practices/${shipped}`),
			"shipped practice",
		);
		const { definition } = asRecord(currentVersion, "current version");
		const { name, guidance } = asRecord(definition, "definition");
		await owner.json("POST", `${place}/practices`, {
			slug: `course-${shipped}`,
			kind: "pull_request",
			groupSlug: null,
			position: null,
			definition: {
				name,
				reviewOn: { events: ["new_version"], state: {} },
				appliesWhen: null,
				about: "AUTHOR",
				reads: {
					sources: ["scm.pull-request.core", "scm.pull-request.comments"].map((source) => ({
						source,
						need: "REQUIRED",
					})),
				},
				reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
				criteria: "The workflow of this practice asks its own questions.",
				script: null,
				commentAtPlace: true,
				guidance: {
					whyItMatters: null,
					whatGoodLooksLike: asRecord(guidance, "guidance").whatGoodLooksLike,
					goingWell: null,
					visual: null,
					guide: null,
				},
			},
		});
	}
}

async function publish(owner: Person, place: string) {
	const calibration = `${place}/calibration`;
	const empty = asRecord(
		await owner.json("POST", `${calibration}/workflow`, { workflow, version: null }),
		"workflow",
	);
	const file = {
		...reviewComments,
		criteria: criteria.map((one) => ({
			...one,
			basis: one.basis.map((basis) => ({ ...basis, practice: `course-${basis.practice}` })),
		})),
	};
	const saved = asRecord(
		await owner.json("POST", `${calibration}/edit`, {
			workflow,
			expectedVersion: null,
			draftRevision: empty.draftRevision,
			op: "write",
			files: { "criteria.json": JSON.stringify(file) },
			practices: empty.practices,
		}),
		"saved workflow",
	);
	assert.equal(saved.state, "saved");
	const adopted = asRecord(
		await owner.json("POST", `${calibration}/adopt`, {
			workflow,
			expectedSetting: asRecord(saved.setting, "setting").revision,
			expectedActive: null,
			version: saved.draft,
			runs: [],
			practices: saved.practices,
		}),
		"adopted workflow",
	);
	assert.equal(adopted.state, "adopted");
	assert.equal(Object.keys(asRecord(adopted.practices, "practices")).length, criteria.length);
}

async function nextReview(owner: Person, place: string, connection: string, seen: Set<string>) {
	let last: unknown;
	try {
		return await eventually(
			"the answers of the next Review",
			async () => {
				const { change } = asRecord(
					await owner.json(
						"GET",
						`${place}/practices/reviews/connections/${connection}/last-change`,
					),
					"last change",
				);
				last = change;
				if (change == null) {
					return;
				}
				const { reviewId, status } = asRecord(change, "change");
				if (typeof reviewId !== "string" || seen.has(reviewId) || status !== "COMPLETE") {
					return;
				}
				seen.add(reviewId);
				return asRecord(
					await owner.json("GET", `${place}/practices/reviews/${reviewId}/answers`),
					"answers",
				);
			},
			{ seconds: 75, pause: 750 },
		);
	} catch (error) {
		console.error("Last change before the course stopped", JSON.stringify(last));
		throw error;
	}
}

const records = (value: unknown, name: string) =>
	asArray(value, name).map((one) => asRecord(one, name));

function clarity(answers: Record<string, unknown>) {
	const asked = records(answers.criteria, "criteria").find(({ key }) => key === criteria[0].key);
	assert.ok(asked);
	return {
		asked,
		about: (words: string) =>
			records(asked.checks, "checks").find(({ evidence }) =>
				records(evidence, "evidence").some(({ quote }) => words === quote),
			),
	};
}

/** A reviewer comments, each push gets answers, and the answer of a person outlives the next push. */
export async function reviewTheComments(
	owner: Person,
	place: string,
	connection: string,
	reviewed: string,
	change: Change,
) {
	await practices(owner, place);
	await publish(owner, place);
	const seen = new Set([reviewed]);
	await change.comment(reasoned);
	await change.comment(bare);
	await change.push();
	const first = clarity(await nextReview(owner, place, connection, seen));
	assert.equal(first.about(reasoned)?.optionKey, "clear");
	const wrong = first.about(bare);
	assert.ok(wrong);
	assert.equal(wrong.optionKey, "unclear");
	assert.equal(records(wrong.people, "people")[0]?.login, "reviewer");

	const disputes = `${place}/practices/reviews/disputes`;
	await owner.json("POST", disputes, {
		target: wrong.id,
		about: "ANSWER",
		reason: "The comment above it names the same line and says what to change.",
	});
	const [review] = [...seen].slice(-1);
	const page = `${place}/practices/reviews/${asString(review, "Review ID")}/answers`;
	const disputed = asRecord(await owner.json("GET", page), "answers");
	const [dispute] = records(clarity(disputed).about(bare)?.disputes, "disputes");
	assert.ok(dispute);
	await owner.json("PATCH", `${disputes}/${asString(dispute.id, "dispute ID")}`, {
		decision: "CORRECTED",
		reason: "Both comments are about one line, so the author knows what to change.",
		answer: { status: "ANSWERED", optionKey: "clear" },
		withdrawnFindings: records(disputed.findings, "findings").map(({ versionId }) => versionId),
	});
	const corrected = clarity(asRecord(await owner.json("GET", page), "answers")).about(bare);
	assert.equal(corrected?.optionKey, "clear");
	assert.equal(corrected.fromPerson, true);

	await change.push();
	const second = clarity(await nextReview(owner, place, connection, seen));
	assert.equal(second.about(reasoned)?.optionKey, "clear");
	assert.equal(second.about(bare), undefined);
	assert.deepEqual(
		records(second.asked.notChecked, "not checked").filter(
			({ reason }) => reason === "CORRECTION_STANDS",
		),
		[{ reason: "CORRECTION_STANDS", count: 1 }],
	);
	assert.equal(
		clarity(asRecord(await owner.json("GET", page), "answers")).about(bare)?.endedAt ?? null,
		null,
	);
}
