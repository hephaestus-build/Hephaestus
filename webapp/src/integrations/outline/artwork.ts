import { createElement, lazy, Suspense } from "react";
import {
	nativeViews,
	type Glyph,
	type NativeActivity,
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
import { isAvailableReference } from "@/lib/item-reference";
import { adapter as integration, activityNouns } from "./integration";
import styles from "@/integrations/outline/foundations/Colors.module.css";

const activities = new Map<string, NativeActivity>([
	[
		"PUBLISHED",
		{
			label: "Published",
			icon: Publish,
			noun: activityNouns.PUBLISHED,
			decisive: true,
		},
	],
	["REVISED", { label: "Revised", icon: Edit, noun: activityNouns.REVISED, decisive: false }],
]);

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

const WorkContent = lazy(async () => {
	const content = await import("./components/WorkContent");
	return { default: content.WorkContent };
});

const DocumentFacts = lazy(async () => {
	const content = await import("./components/WorkContent");
	return { default: content.DocumentFacts };
});

const DocumentRevisions = lazy(async () => {
	const content = await import("./components/WorkContent");
	return { default: content.DocumentRevisions };
});

export const adapter = {
	workDetail({ outline, revision, item }, level) {
		if (!outline || !isAvailableReference(item.reference)) {
			return;
		}
		const detail = outline.revision === revision ? { ...outline, revision: undefined } : outline;
		const { origin } = item.reference;
		const revisions = outline.revisions.filter(
			({ author }) =>
				isAvailableReference(author) &&
				author.origin.sourceKey === origin.sourceKey &&
				author.origin.provider === origin.provider,
		);
		return {
			historyDetails:
				revisions.length > 0
					? createElement(DocumentRevisions, { revisions, level, itemId: item.id })
					: undefined,
			content: createElement(WorkContent, { detail, level, origin }),
			sidebar: createElement(
				Suspense,
				{ fallback: null },
				createElement(DocumentFacts, { detail, place: item.reference.place, origin }),
			),
		};
	},
	...integration,
	activity: (kind: string) => activities.get(kind),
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
