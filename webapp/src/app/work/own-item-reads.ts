import { createElement, lazy } from "react";

import type { OwnItemRead } from "@/domain/integrations/contract/define-integration";
import {
	readFigJamBoard,
	readFigmaFile,
} from "@/modules/context/integrations/figma/work/figma-work-cache";
import { readOutlineDocument } from "@/modules/context/integrations/outline/work/outline-document-cache";
import { readSlackThread } from "@/modules/context/integrations/slack/work/slack-thread-cache";

const FigmaFile = lazy(async () => {
	const page = await import("./FigmaFileContainer");
	return { default: page.FigmaFileContainer };
});

const figma: OwnItemRead = async (path, signal, type) => {
	if (type === "figma.file") {
		const [file, { ownFile }] = await Promise.all([
			readFigmaFile(path, signal),
			import("@/integrations/figma/items/file/own-file"),
		]);
		return ownFile(file, (parts, anchor, frame) =>
			createElement(FigmaFile, { path, file, parts, ...frame, key: anchor }),
		);
	}
	const [board, { ownBoard }] = await Promise.all([
		readFigJamBoard(path, signal),
		import("@/integrations/figma/items/board/own-board"),
	]);
	return ownBoard(board);
};

const outline: OwnItemRead = async (path, signal) => {
	const [document, { ownDocument }] = await Promise.all([
		readOutlineDocument(path, signal),
		import("@/integrations/outline/items/document/own-document"),
	]);
	return ownDocument(document);
};

const slack: OwnItemRead = async (path, signal) => {
	const [thread, { ownThread }] = await Promise.all([
		readSlackThread(path, signal),
		import("@/integrations/slack/items/thread/own-thread"),
	]);
	return ownThread(thread);
};

/**
 * The tools whose items have a read of their own, by provider. Each joins the request with what the
 * tool makes of its answer. The views of a tool load when somebody opens an item of it.
 */
export const ownItemReads: ReadonlyMap<string, OwnItemRead> = new Map([
	["FIGMA", figma],
	["OUTLINE", outline],
	["SLACK", slack],
]);
