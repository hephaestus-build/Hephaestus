import { Badge } from "@/integrations/slack/components/Badge";
import type { Person } from "./Person";
import p from "./person.module.css";

export function Name({ person }: { person: Person }) {
	return (
		<>
			<bdi className={p.name}>{person.name}</bdi>
			{(person.role === "App" ||
				person.role === "Workflow" ||
				person.role === "Single-Channel Guest" ||
				person.role === "Multi-Channel Guest") && <Badge kind={person.role} />}
			{person.status && (
				<span className={p.status} role="img" aria-label={person.status.text}>
					{person.status.emoji}
				</span>
			)}
		</>
	);
}
