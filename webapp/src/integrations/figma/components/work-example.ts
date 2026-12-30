import type { FigJamDetail, GetWorkItemResponse } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { hoursBefore } from "@/stories/story-clock";

const origin = { provider: "FIGMA", sourceKey: "FIGMA/cloud" };
const mina = exampleReference({
	...origin,
	kind: "person",
	id: "f-mina",
	title: "Mina Park",
	url: "https://www.figma.com/@minapark",
});

const yellow = "#FFE299";
const green = "#B3EFBD";
const blue = "#A8DAFF";
const pink = "#FFC2EC";

function sticky(
	id: string,
	column: number,
	row: number,
	color: string,
	authorName: string,
	text: string,
) {
	return {
		id,
		kind: "sticky",
		color,
		authorName,
		text,
		bounds: { x: 40 + column * 270, y: 110 + row * 270, width: 240, height: 240 },
	};
}

const heard = {
	id: "12:4",
	title: "What riders told us",
	bounds: { x: 0, y: 0, width: 890, height: 660 },
	elements: [
		{
			id: "12:5",
			kind: "text",
			text: "Five riders, saved routes with a closed stop",
			bounds: { x: 40, y: 36, width: 620, height: 44 },
		},
		sticky("12:6", 0, 0, yellow, "Eli West", "I walked to the stop and the gate was locked."),
		sticky("12:7", 1, 0, yellow, "Lin Shah", "The map still showed the stop as open."),
		sticky(
			"12:8",
			2,
			0,
			pink,
			"Eli West",
			"I thought the app lost my route when one stop was gone.",
		),
		sticky("12:9", 0, 1, green, "Lin Shah", "Tell me when it opens again."),
		sticky(
			"12:10",
			1,
			1,
			green,
			"Mina Park",
			"I plan the evening before. I need to know then, not at the gate.",
		),
	],
	notes: [],
};

const next = {
	id: "12:20",
	title: "What we try next",
	bounds: { x: 0, y: 0, width: 890, height: 400 },
	elements: [
		sticky("12:21", 0, 0, blue, "Mina Park", "Keep the stop. Mark it closed."),
		sticky("12:22", 1, 0, blue, "Lin Shah", "Show the reopening date under the name."),
		{
			id: "12:23",
			kind: "shape",
			text: "Test with three riders on Thursday",
			bounds: { x: 600, y: 170, width: 250, height: 120 },
		},
	],
	notes: [],
};

const detail: FigJamDetail = {
	submittedBy: mina,
	submittedAt: hoursBefore(5),
	sections: [heard, next],
};

/** A complete board: both sections, every note in its position with its words and its writer. */
export const boardWork = {
	asOf: hoursBefore(1),
	item: {
		id: "7303",
		kind: "design.board",
		lastActivityAt: hoursBefore(5),
		lastActivityKind: "SUBMITTED",
		reference: exampleReference({
			...origin,
			kind: "design.board",
			id: "7303",
			itemId: "7303",
			title: "Closed stops: what riders need",
			url: "https://www.figma.com/board/Qm3xV8n2LpT7/Closed-stops",
		}),
	},
	figma: detail,
	history: [{ kind: "SUBMITTED", occurredAt: hoursBefore(5), actor: mina }],
	relations: [],
} satisfies GetWorkItemResponse;

export const boardDetail = detail;
