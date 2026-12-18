"use client";

import { createParts } from "@ui-sdk/react/primitive";

import { messageLog } from "./message-log";

export const {
	Root: MessageLogRoot,
	Start: MessageLogStart,
	List: MessageLogList,
	Row: MessageLogRow,
	Room: MessageLogRoom,
} = createParts(messageLog, { start: "div", list: "div", row: "div", room: "div" });
