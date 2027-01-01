import { Avatar as Frame, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { getInitials } from "@/domain/people/avatar";
import { Direct } from "@/integrations/slack/foundations/glyphs";
import { portrait } from "@/integrations/slack/foundations/metrics";
import type { Person } from "@/integrations/slack/items/thread/Person";
import { Presence } from "./Presence";
import p from "@/integrations/slack/items/thread/person.module.css";

export function Avatar({
	person,
	size = portrait.message,
	presence,
}: {
	person: Person;
	size?: number;
	presence?: Person["presence"];
}) {
	return (
		<span className={p.photo}>
			<Frame aria-hidden className={p.portrait} style={{ "--portrait-size": `${size}px` }}>
				{person.unknown !== true && (
					<AvatarImage src={person.photo} alt="" referrerPolicy="no-referrer" />
				)}
				<AvatarFallback className={size < portrait.reply ? "text-2xs" : "text-xs"}>
					{person.unknown === true ? <Direct size={size / 2} /> : getInitials(person.name)}
				</AvatarFallback>
			</Frame>
			{person.organization ? (
				<img
					className={p.corner}
					src={person.organization.logo}
					alt={person.organization.name}
					referrerPolicy="no-referrer"
				/>
			) : (
				presence && (
					<span className={p.corner}>
						<Presence value={presence} />
					</span>
				)
			)}
		</span>
	);
}
