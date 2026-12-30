import {
	nativeViews,
	type Glyph,
	type Artwork,
	type NativeState,
} from "@/integrations/define-integration";
import {
	Archive,
	Collection,
	Comment,
	History,
	Input,
	Document,
	Group,
	User,
	Edit,
	Drafts,
	Publish,
	QuestionMark,
	Trash,
} from "@/integrations/outline/foundations/glyphs";
import { adapter as integration } from "./integration";
import styles from "@/integrations/outline/foundations/Colors.module.css";

const kinds = new Map<string, Glyph>([
	["docs.document", Document],
	["docs.document.published", Publish],
	["docs.document.updated", Edit],
	["docs.document.archived", Archive],
	["collection", Collection],
	["comment", Comment],
	["person", User],
	["account", User],
	["team", Group],
	["docs.collection", Collection],
	["docs.comment", Comment],
	["docs.revision", History],
	["docs.template", Input],
]);

const ink = styles.ink ?? "";
const slate = styles.slate ?? "";

export const documentStates = {
	ACTIVE: { label: "Active", icon: Document, ink },
	ARCHIVED: { label: "Archived", icon: Archive, ink: slate },
	DRAFT: { label: "Draft", icon: Drafts, ink: slate },
	PUBLISHED: { label: "Published", icon: Publish, ink },
	DELETED: { label: "Deleted", icon: Trash, ink: slate },
	UNKNOWN: { label: "Unknown status", icon: QuestionMark, ink: slate },
} satisfies Record<string, NativeState>;

const states = new Map<string, NativeState>(Object.entries(documentStates));

export const adapter = {
	...integration,
	...nativeViews(async () => import("@/integrations/outline/items/document/Preview")),

	kind(kind: string) {
		return kinds.get(kind);
	},
	state(kind, state) {
		// The item facts distinguish archived from active. Active says nothing about publication.
		if (kind !== "docs.document" || state === "UNKNOWN") {
			return;
		}
		return states.get(state);
	},
} satisfies Artwork;
