/**
 * One icon for each concept of the product, wherever the concept shows. The navigation, tables, empty
 * states and settings all take it from here. A kind of work has its icon in `lib/item-kinds.ts`.
 */
export {
	/** A program that acts for someone: the sandboxed runtime of a review, an AI client. Never Hephaestus. */
	Bot as AgentIcon,
	/** AI itself: models, the AI choice. */
	Sparkles as AiIcon,
	/** A connection to another service. `PlugZap` says that one is broken. */
	Plug as ConnectionIcon,
	/** A conversation with Hephaestus. A thread between people is `MessagesSquare`. */
	MessageCircle as ConversationIcon,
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
