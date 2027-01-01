import type { ContextWords } from "@/domain/items/context/context";
import { glyph } from "@/integrations/figma/foundations/glyphs";

/** What Figma has besides the common types, and its own word where it has one. */
export const context = {
	relations: {
		contained_in: { from: "Project", to: "File" },
		about: { from: "Pinned to", to: "Comment" },
		"figma.branch_of": { group: "structure", from: "Branch of", to: "Branch" },
		"figma.instance_of": { group: "content", from: "Instance of", to: "Instance" },
		"figma.dev_resource": { group: "work", from: "Dev resource", to: "Linked from" },
	},
	events: {
		new_version: { label: "Version saved", icon: glyph("version") },
		comment_added: { label: "Commented", icon: glyph("comment") },
		thread_resolved: { label: "Comment resolved", icon: glyph("resolved") },
		"figma.library_publish": { label: "Library published", icon: glyph("publish") },
		"figma.dev_mode_status_update": { label: "Dev status changed", icon: glyph("code") },
		"figma.branch_merged": { label: "Branch merged", icon: glyph("merge") },
	},
	parts: { node: "layer" },
} satisfies ContextWords;
