import { millisecondsInDay } from "date-fns/constants";

import type { FigJamBoardRow, FigJamInsights } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore, STORY_NOW } from "@/stories/story-clock";

function board(
	id: string,
	title: string,
	facts: Omit<FigJamBoardRow, "id" | "reference">,
): FigJamBoardRow {
	return {
		...facts,
		id,
		reference: exampleReference({
			provider: "FIGMA",
			sourceKey: "FIGMA/cloud",
			kind: "design.board",
			id,
			itemId: id,
			title,
		}),
	};
}

export const boards: FigJamBoardRow[] = [
	board("81", "Closed stops: what riders need", {
		submittedAt: hoursBefore(5),
		expiresAt: daysBefore(-25),
		extent: "WHOLE_PAGE",
		submissions: 3,
		sections: 2,
		stickies: 7,
	}),
	// The newest submission was deleted just now, so its size is not known.
	board("82", "Retrospective of the winter release", {
		submittedAt: daysBefore(12),
		expiresAt: daysBefore(-18),
		extent: "PART_OF_PAGE",
		submissions: 1,
	}),
];

export const longBoard: FigJamBoardRow = board(
	"long",
	"Closed stops, winter timetable and the reopening dates: what riders told us in five interviews and two workshops at East Quay",
	{
		submittedAt: daysBefore(2),
		expiresAt: daysBefore(-28),
		extent: "WHOLE_PAGE",
		submissions: 41,
		sections: 118,
		stickies: 2410,
	},
);

export const manyBoards: FigJamBoardRow[] = Array.from({ length: 60 }, (_, index) =>
	board(`many-${index + 1}`, `Workshop ${index + 1}`, {
		submittedAt: daysBefore(index),
		expiresAt: daysBefore(index - 30),
		extent: "WHOLE_PAGE",
		submissions: (index % 3) + 1,
		sections: index % 5,
		stickies: index * 3,
	}),
);

const today = Math.floor(STORY_NOW / millisecondsInDay) * millisecondsInDay;

/** The last 30 UTC days, today included. */
export const month = {
	from: new Date(today - 29 * millisecondsInDay),
	to: new Date(today + millisecondsInDay),
};

export const boardInsights: FigJamInsights = {
	asOf: new Date(STORY_NOW),
	boards: { count: 4, query: "" },
	submissions: 9,
	stickies: 73,
	days: [3, 9, 10, 17, 29].map((day, index) => ({
		day: new Date(month.from.getTime() + day * millisecondsInDay),
		boards: { count: 1, query: "" },
		submissions: (index % 3) + 1,
	})),
};
