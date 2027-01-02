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
import { useArtwork, workGlyph } from "@/domain/integrations/artwork";
import type { Artwork, Glyph } from "@/domain/integrations/contract/define-integration";
import { toolByProvider } from "@/domain/integrations/tools";
import type { Visible } from "@/domain/items/item-reference";
import { isRemovedReference } from "@/domain/navigation/reference-visibility";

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
export function presentation(to: Visible, adapter?: Artwork) {
	const tool = toolByProvider.get(to.origin.provider);
	const mark = tool?.mark;
	const neutral = "text-muted-foreground";
	if (isRemovedReference(to)) {
		return { mark, icon: ArchiveIcon, ink: neutral, label: "Removed" };
	}
	const definition = to.state && adapter?.state?.(to.kind, to.state.code);
	const specific = to.kind === "tool" ? mark : adapter?.kind?.(to.kind, to.traits);
	const kindIcon = specific ?? mark ?? otherKinds.get(to.kind) ?? workGlyph(to.kind);
	const fallback = to.state && (!mark || to.kind === "tool") ? CircleHelpIcon : kindIcon;
	return {
		mark,
		icon:
			(to.kind === "chat.message" || to.kind === "message" || to.kind === "outline.document") &&
			specific
				? specific
				: (definition?.icon ?? fallback),
		ink: definition?.ink ?? (to.kind === "tool" && mark ? "text-foreground" : neutral),
		label:
			to.state && tool?.hideState?.(to.kind, to.state.code) === true ? undefined : to.state?.name,
	};
}

export function usePresentation(to: Visible) {
	const artwork = useArtwork(
		isRemovedReference(to) || to.kind === "tool" ? undefined : to.origin.provider,
	);
	return presentation(to, artwork);
}
