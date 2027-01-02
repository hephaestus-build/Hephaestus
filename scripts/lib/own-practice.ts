import type { Api } from "./e2e-llm.ts";
import { asArray, asRecord, asString } from "./json.ts";

export interface OwnPractice {
	key: string;
	name: string;
	summary: string;
	page: string;
}

/** Publishes a practice of the workspace's own, and lets Hephaestus check work of `itemKind` against it. */
export async function checkWorkAgainst(
	api: Api,
	place: string,
	{ key, ...words }: OwnPractice,
	itemKind: string,
) {
	const entry = `${place}/learning/entries/${key}`;
	await api("POST", `${place}/learning/entries`, {
		key,
		type: "PRACTICE",
		icon: null,
		color: null,
		helpsWith: [],
		content: {
			...words,
			pictures: [],
			doneWhen: null,
			minutes: null,
			source: "PAGE",
			webAddress: null,
			place: null,
		},
	});
	const { revision } = asRecord(await api("GET", `${entry}/draft`), "draft");
	await api("POST", `${entry}/draft/publish`, { expectedRevision: revision });
	await api("PUT", `${place}/workflows/from-practices/${key}`, { itemKind });
}

/** Turns off every other Workflow of the workspace, so only work against these practices is reviewed. Runs again safely. */
export async function reviewOnlyAgainst(
	api: Api,
	place: string,
	checks: { practice: OwnPractice; itemKind: string; events: string[] }[],
) {
	const workflows = `${place}/workflows`;
	const made = new Set<unknown>();
	for (const row of asArray(await api("GET", workflows), "workflows")) {
		const workflow = asRecord(row, "workflow");
		made.add(workflow.madeFrom);
		await api("PATCH", `${workflows}/${asString(workflow.key, "workflow key")}`, { on: false });
	}
	for (const { practice, itemKind, events } of checks) {
		if (!made.has(practice.key)) {
			await checkWorkAgainst(api, place, practice, itemKind);
		}
		await api("PATCH", `${workflows}/${practice.key}`, { on: true, events });
	}
}
