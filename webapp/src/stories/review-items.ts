import type { ItemRef } from "@/api/types.gen";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { exampleReference } from "@/stories/integrations/test-data";

const validation = "HephaestusTest/practice-validation";
const tracker = "HephaestusTest/MaxTestRepo";

export const pullRequest = (number: number) =>
	({
		id: String(1000 + number),
		kind: ITEM_KIND.pullRequest,
		reference: exampleReference({
			id: String(number),
			provider: "GITHUB",
			kind: ITEM_KIND.pullRequest,
			nativeLabel: `#${number}`,
			url: `https://github.com/${validation}/pull/${number}`,
			place: exampleReference({
				provider: "GITHUB",
				kind: ITEM_KIND.repository,
				id: "1",
				path: validation,
			}),
		}),
	}) satisfies ItemRef;

export const issue = (number: number) =>
	({
		id: String(2000 + number),
		kind: ITEM_KIND.issue,
		reference: exampleReference({
			id: String(number),
			provider: "GITHUB",
			kind: ITEM_KIND.issue,
			nativeLabel: `#${number}`,
			url: `https://github.com/${tracker}/issues/${number}`,
			place: exampleReference({
				provider: "GITHUB",
				kind: ITEM_KIND.repository,
				id: "2",
				path: tracker,
			}),
		}),
	}) satisfies ItemRef;

const CHANNELS = ["#releases", "#incidents", "#backend-review"];

export const conversation = (label: string) =>
	({
		id: String(3000 + CHANNELS.indexOf(label) + 1),
		kind: ITEM_KIND.thread,
		reference: exampleReference({
			id: label,
			kind: ITEM_KIND.thread,
			provider: "SLACK",
			nativeLabel: label,
		}),
	}) satisfies ItemRef;

export const document = (id: number, title: string) =>
	({
		id: String(4000 + id),
		kind: ITEM_KIND.document,
		reference: exampleReference({
			id: String(id),
			kind: ITEM_KIND.document,
			provider: "OUTLINE",
			title,
			url: `https://outline.example.com/doc/${id}`,
		}),
	}) satisfies ItemRef;
