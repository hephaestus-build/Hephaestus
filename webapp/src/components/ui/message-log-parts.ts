"use client";

import { createParts } from "@ui-sdk/react/primitive";

import { messageLog } from "./message-log";

export const {
	Root: MessageLogRoot,
	List: MessageLogList,
	Row: MessageLogRow,
	Room: MessageLogRoom,
} = createParts(messageLog, { list: "div", row: "div", room: "div" });
