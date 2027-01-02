import { createLucideIcon } from "lucide-react";

/**
 * One icon for each concept of the product, wherever the concept shows. The navigation, tables, empty
 * states and settings all take it from here. A kind of work has its icon in `lib/item-kinds.ts`.
 */
export {
	/** A program that acts for someone: the sandboxed runtime of a review, an AI client. Never Hephaestus. */
	Bot as AgentIcon,
	/** A connection to another service. `PlugZap` says that one is broken. */
	Plug as ConnectionIcon,
	/** A conversation with Hephaestus. A thread between people is `MessagesSquare`. */
	MessageCircle as ConversationIcon,
	/** What somebody can get better at, with what to try and what helps. */
	GraduationCap as LearningIcon,
	/** Where to go next: programs, the feedback that people get. */
	Compass as MentoringIcon,
	/** The server and what its operator decides. */
	Server as InstanceIcon,
	Folder as PracticeGroupIcon,
	ClipboardCheck as PracticeIcon,
	Shield as PrivacyIcon,
	/** Hephaestus checks work against practices. */
	SearchCheck as ReviewIcon,
	Settings as SettingsIcon,
	/** Pull requests, issues and other items that people work on. */
	ListTodo as WorkIcon,
	Building2 as WorkspaceIcon,
} from "lucide-react";

/** AI itself: models, the AI choice. The letters say it, where sparkles or a chip only hint at it. */
export const AiIcon = createLucideIcon("ai", [
	["rect", { x: "2", y: "3", width: "20", height: "18", rx: "4", key: "frame" }],
	["path", { d: "M6.5 16 9.75 8 13 16", key: "a" }],
	["path", { d: "M7.75 13.25h4", key: "a-bar" }],
	["path", { d: "M17 8v8", key: "i" }],
]);
