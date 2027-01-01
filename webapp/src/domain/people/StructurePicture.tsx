import { cn } from "cn";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Avatar, AvatarImage, AvatarFallback } from "@/components/ui/avatar";
import { getInitials } from "@/domain/people/avatar";

/** What the picture of an organization, group, team or other structure is drawn from. */
export interface PicturedStructure {
	name: string;
	icon: Glyph;
	mark?: Glyph;
	avatarUrl?: string;
}

// A small picture gives its tool's mark room beside it: on the picture, the mark would hide the initials.
// The mark names its size as a class, because a button around the picture sizes each unsized icon.
const PICTURE = {
	sm: { box: "h-6 w-8", face: "size-6", icon: 16, mark: "size-3", corner: "end-0 -bottom-1.5" },
	default: {
		box: "size-8",
		face: "size-8",
		icon: 24,
		mark: "size-4",
		corner: "-end-1.5 -bottom-1",
	},
	lg: { box: "size-10", face: "size-10", icon: 32, mark: "size-4", corner: "-end-1.5 -bottom-1" },
} as const;

/**
 * The picture of an organization, group, team or other structure: its own image or initials with the tool's mark on the corner, or the
 * icon of its kind. The box has one width per size, so that the names after it line up.
 */
export function StructurePicture({
	structure,
	size = "sm",
}: {
	structure: PicturedStructure;
	size?: "sm" | "default" | "lg";
}) {
	const Mark = structure.mark;
	const { box, face, icon, mark, corner } = PICTURE[size];
	return (
		<span className={cn("relative inline-flex shrink-0 items-center", box)} aria-hidden>
			{structure.avatarUrl === undefined && !Mark ? (
				<span className={cn("inline-flex items-center justify-center", face)}>
					<structure.icon size={icon} />
				</span>
			) : (
				<Avatar size={size} shape="square">
					<AvatarImage src={structure.avatarUrl} alt="" />
					<AvatarFallback>{getInitials(structure.name)}</AvatarFallback>
				</Avatar>
			)}
			{Mark && (
				<span
					className={cn(
						"absolute inline-flex rounded-full bg-background ring-2 ring-background",
						corner,
					)}
				>
					<Mark className={mark} aria-hidden />
				</span>
			)}
		</span>
	);
}
