import { FileTextIcon, MapPinIcon, MessageSquareTextIcon } from "lucide-react";

import { ConversationIcon } from "@/components/icons/concept-icons";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/** The form of one copy of feedback. */
export const FEEDBACK_COPY_KIND_DEFS = {
	SUMMARY: {
		label: "Summary",
		icon: MessageSquareTextIcon,
		badgeVariant: "outline",
		description: "One comment on the work as a whole.",
	},
	LINE_NOTE: {
		label: "Comment at a place",
		icon: MapPinIcon,
		badgeVariant: "outline",
		description: "Shown beside the part of the work it describes.",
	},
	FILE_NOTE: {
		label: "Comment on a file",
		icon: FileTextIcon,
		badgeVariant: "outline",
		description: "Shown on one file.",
	},
	CHAT_TURN: {
		label: "Conversation answer",
		icon: ConversationIcon,
		badgeVariant: "outline",
		description: "Raised by Hephaestus in an answer in the developer’s conversation.",
	},
} satisfies StatusDefs<string>;
