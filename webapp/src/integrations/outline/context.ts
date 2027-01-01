import type { ContextWords } from "@/integrations/context/context";
import {
	Archive,
	Comment,
	Edit,
	Move,
	Publish,
	Resolve,
	Restore,
	Unpublish,
	UserAdd,
	UserRemove,
} from "@/integrations/outline/foundations/glyphs";

/** What Outline has besides the common types, and its own word where it has one. */
export const context = {
	relations: {
		contained_in: { from: "Collection", to: "Document" },
		child_of: { from: "Nested under", to: "Nested document" },
		mentions: { from: "Links to", to: "Backlink" },
		author_of: { to: "Created by" },
		participates_in: { to: "Collaborator" },
		"outline.updated_by": { group: "people", from: "Last edited by", to: "Last edited" },
	},
	events: {
		opened: { label: "Published", icon: Publish },
		new_version: { label: "Edited", icon: Edit },
		comment_added: { label: "Commented", icon: Comment },
		thread_resolved: { label: "Comment resolved", icon: Resolve },
		"outline.documents.unpublish": { label: "Unpublished", icon: Unpublish },
		"outline.documents.move": { label: "Moved", icon: Move },
		"outline.documents.archive": { label: "Archived", icon: Archive },
		"outline.documents.unarchive": { label: "Restored", icon: Restore },
		"outline.documents.add_user": { label: "Person added", icon: UserAdd },
		"outline.documents.remove_user": { label: "Person removed", icon: UserRemove },
	},
} satisfies ContextWords;
