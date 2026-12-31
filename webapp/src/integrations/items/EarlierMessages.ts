import { createContext, type ComponentType, type ReactElement } from "react";
import type { SlackMessage } from "@/api/types.gen";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

export interface EarlierReplies extends MorePages {
	/** The replies that are loaded, oldest first. */
	replies: readonly SlackMessage[];
}

export interface EarlierMessagesProps {
	workspaceSlug: string;
	itemId: string;
	/** Where the messages of the thread that are here start. */
	cursor: string;
	children: (earlier: EarlierReplies) => ReactElement;
}

/** Reads the older replies of a long thread. The page of the workspace gives it, because it reads. */
export const EarlierMessages = createContext<ComponentType<EarlierMessagesProps> | undefined>(
	undefined,
);
