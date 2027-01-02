import { cn } from "cn";
import { portrait } from "@/integrations/slack/foundations/metrics";
import type { Person } from "@/integrations/slack/items/thread/Person";
import { formatNumber } from "@/lib/numbers";
import { Avatar } from "./Avatar";
import s from "@/integrations/slack/foundations/Colors.module.css";
import p from "@/integrations/slack/foundations/tokens.module.css";

export interface Members {
	people: readonly Person[];
	count?: number;
}
export function AvatarStack({
	members,
	overlap = false,
	small = false,
}: {
	members: Members;
	overlap?: boolean;
	small?: boolean;
}) {
	return (
		<span className={cn(s.root, p.faces)} data-overlap={overlap}>
			{members.people.slice(0, overlap ? 3 : 5).map((person, index) => (
				<span key={index}>
					<Avatar person={person} size={small ? portrait.tiny : portrait.reply} />
					<span className={person.photo === undefined ? undefined : "sr-only"}>{person.name}</span>
				</span>
			))}
			{members.count !== undefined && (
				<span className={p.total}>
					{formatNumber(members.count)}
					<span className="sr-only">{members.count === 1 ? " member" : " members"}</span>
				</span>
			)}
		</span>
	);
}
