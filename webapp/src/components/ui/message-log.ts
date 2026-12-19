import { createController, css, definePrimitive, direct } from "@ui-sdk/core";
import type { ScrollAreaController } from "@ui-sdk/core/scroll-area";

import {
	createScrollAnchor,
	type ScrollAnchor,
	type ScrollAnchorRowProps,
	type ScrollAnchorState,
} from "./scroll-anchor";

type MessageLogController = Pick<
	ScrollAnchor,
	"endWasInView" | "leaveAnchor" | "scrollToEnd" | "scrollToMessage"
>;

export const createMessageLogController = () => createController<MessageLogController>();

export interface MessageLogOptions {
	/** How much of the row above an anchor stays in view when the anchor scrolls near the top. */
	peek: number;
	scrollArea: ScrollAreaController;
	controller?: MessageLogController;
	/** Runs when the view is at the start, once for each number of rows. */
	onStart?: () => void;
}

/** A conversation's rows inside UI SDK's scroll area, placed by `createScrollAnchor`. */
export const messageLog = definePrimitive({
	name: "message-log",
	options: { peek: "number", scrollArea: "value", controller: "value", onStart: "callback" },
	state: (_options: MessageLogOptions): ScrollAnchorState => ({ room: 0, gap: 0 }),
	api: (context) => {
		const { peek, scrollArea } = context.options();
		const anchor = createScrollAnchor(context, {
			slot: "row",
			peek,
			scrollArea,
			onStart: () => context.options().onStart?.(),
		});
		return {
			bindLog: anchor.bindLog,
			endWasInView: anchor.endWasInView,
			leaveAnchor: anchor.leaveAnchor,
			scrollToEnd: anchor.scrollToEnd,
			scrollToMessage: anchor.scrollToMessage,
		};
	},
	slots: (slot) => ({
		root: slot({}),
		list: slot({
			role: "log",
			attrs: () => ({ "aria-relevant": "additions" }),
			bind: (el, { api }) => api.bindLog(el),
		}),
		row: slot<ScrollAnchorRowProps>({
			props: { value: "string", anchor: "boolean" },
			attrs: (_state, { props }) => ({
				"data-message-id": props.value,
				"data-scroll-anchor": props.anchor === true ? "" : undefined,
			}),
		}),
		// The anchor sets the room and scrolls in one call, so the room's height cannot wait for a render.
		room: slot({
			direct: direct(["hidden", "style"]),
			attrs: ({ room, gap }) => ({
				"aria-hidden": "true",
				hidden: room === 0 ? "" : undefined,
				style: css({ "--message-log-room": `${room}px`, "--message-log-gap": `${gap}px` }),
			}),
		}),
	}),
	agent: { actions: [] },
});
