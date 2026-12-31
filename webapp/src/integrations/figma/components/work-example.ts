import type { FigJamBoardPage, FigJamNoteNode, FigJamSectionNode } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

const origin = { provider: "FIGMA", sourceKey: "FIGMA/cloud" };
const yellow = "#FFE299";
const green = "#B3EFBD";
const blue = "#A8DAFF";
const pink = "#FFC2EC";

type Place = [column: number, row: number];

function sticky(
	parentId: string,
	id: string,
	[column, row]: Place,
	color: string,
	authorName: string,
	text: string,
): FigJamNoteNode {
	return {
		kind: "NOTE",
		form: "sticky",
		id,
		parentId,
		color,
		authorName,
		text,
		bounds: { x: 40 + column * 270, y: 110 + row * 270, width: 240, height: 240 },
	};
}

const heard: FigJamSectionNode = {
	kind: "SECTION",
	id: "12:4",
	name: "What riders told us",
	bounds: { x: 0, y: 0, width: 890, height: 660 },
};
const next: FigJamSectionNode = {
	kind: "SECTION",
	id: "12:20",
	name: "What we try next",
	bounds: { x: 0, y: 0, width: 890, height: 400 },
};

/** A complete board: both sections, every note in its position with its words and its writer. */
export const boardPage: FigJamBoardPage = {
	work: {
		asOf: hoursBefore(1),
		revision: "4481",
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
		relations: [],
	},
	board: {
		submittedAt: hoursBefore(5),
		expiresAt: daysBefore(-25),
		extent: "WHOLE_PAGE",
		submissions: [{ revision: "4481", submittedAt: hoursBefore(5) }],
		leftOut: [],
		nodes: [
			heard,
			{
				kind: "NOTE",
				form: "text",
				id: "12:5",
				parentId: heard.id,
				text: "Five riders, saved routes with a closed stop",
				bounds: { x: 40, y: 36, width: 620, height: 44 },
			},
			sticky(
				heard.id,
				"12:6",
				[0, 0],
				yellow,
				"Eli West",
				"I walked to the stop and the gate was locked.",
			),
			sticky(
				heard.id,
				"12:7",
				[1, 0],
				yellow,
				"Lin Shah",
				"The map still showed the stop as open.",
			),
			sticky(
				heard.id,
				"12:8",
				[2, 0],
				pink,
				"Eli West",
				"I thought the app lost my route when one stop was gone.",
			),
			sticky(heard.id, "12:9", [0, 1], green, "Lin Shah", "Tell me when it opens again."),
			sticky(
				heard.id,
				"12:10",
				[1, 1],
				green,
				"Mina Park",
				"I plan the evening before. I need to know then, not at the gate.",
			),
			next,
			sticky(next.id, "12:21", [0, 0], blue, "Mina Park", "Keep the stop. Mark it closed."),
			sticky(next.id, "12:22", [1, 0], blue, "Lin Shah", "Show the reopening date under the name."),
			{
				kind: "NOTE",
				form: "shape",
				id: "12:23",
				parentId: next.id,
				text: "Test with three riders on Thursday",
				bounds: { x: 600, y: 170, width: 250, height: 120 },
			},
		],
	},
};
