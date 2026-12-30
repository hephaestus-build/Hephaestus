import { BellOffIcon, CircleIcon } from "lucide-react";
import { Huddle } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import type { Person } from "@/integrations/slack/items/thread/Person";
import p from "@/integrations/slack/items/thread/person.module.css";

export function Presence({ value }: { value: NonNullable<Person["presence"]> }) {
	const Icon = {
		Active: CircleIcon,
		Away: CircleIcon,
		"Notifications paused": BellOffIcon,
		"In a huddle": Huddle,
	}[value];
	return (
		<span className={p.presence} data-presence={value} role="img" aria-label={value}>
			<Icon size={value === "Active" || value === "Away" ? icon.tiny : icon.caret} aria-hidden />
		</span>
	);
}
