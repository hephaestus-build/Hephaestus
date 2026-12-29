import {
	ArchiveIcon,
	CircleCheckIcon,
	CircleHelpIcon,
	CodeIcon,
	GitBranchIcon,
	GitCommitHorizontalIcon,
	HashIcon,
	ListChecksIcon,
	MessageSquareIcon,
	TagIcon,
	UserIcon,
	UsersIcon,
} from "lucide-react";
import type { Glyph, LibraryAdapter } from "@/integrations/define-integration";
import { adapters, workGlyph } from "@/integrations/registry";
import { isRemovedReference, type Visible } from "@/lib/item-reference";

const artwork = new Map<string, LibraryAdapter>(
	adapters.map((adapter) => [adapter.provider, adapter]),
);
const otherKinds = new Map<string, Glyph>([
	["branch", GitBranchIcon],
	["message", MessageSquareIcon],
	["channel", HashIcon],
	["comment", MessageSquareIcon],
	["collection", ArchiveIcon],
	["person", UserIcon],
	["account", UserIcon],
	["team", UsersIcon],
	["scm.commit", GitCommitHorizontalIcon],
	["scm.branch", GitBranchIcon],
	["scm.check", ListChecksIcon],
	["scm.label", TagIcon],
	["chat.channel", HashIcon],
	["chat.message", MessageSquareIcon],
	["scm.snippet", CodeIcon],
	["check", CircleCheckIcon],
]);

/** Unknown codes keep their server label. A glyph cannot confer a capability. */
export function presentation(to: Visible) {
	const adapter = artwork.get(to.origin.provider);
	const mark = adapter?.mark;
	const neutral = "text-muted-foreground";
	if (isRemovedReference(to)) {
		return { mark, icon: ArchiveIcon, ink: neutral, label: "Removed" };
	}
	const definition = to.state && adapter?.state?.(to.kind, to.state.code);
	const specific = to.kind === "tool" ? mark : adapter?.kind?.(to.kind, to.traits);
	const kindIcon = specific ?? otherKinds.get(to.kind) ?? workGlyph(to.kind);
	const fallback = to.state === undefined ? kindIcon : CircleHelpIcon;
	return {
		mark,
		icon:
			(to.kind === "chat.message" || to.kind === "docs.document") && specific
				? specific
				: (definition?.icon ?? fallback),
		ink: definition?.ink ?? (to.kind === "tool" && mark ? "text-foreground" : neutral),
		label: to.state?.name,
	};
}
