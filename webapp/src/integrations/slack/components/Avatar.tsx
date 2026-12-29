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
	if (person.photo === undefined) {
		return presence ? <Presence value={presence} /> : null;
	}
	return (
		<span className={p.photo}>
			<img src={person.photo} alt="" width={size} height={size} referrerPolicy="no-referrer" />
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
