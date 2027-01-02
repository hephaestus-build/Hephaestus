import { cn } from "cn";
import { Avatar } from "@/integrations/slack/components/Avatar";
import { Timestamp } from "@/integrations/slack/components/Timestamp";
import { portrait } from "@/integrations/slack/foundations/metrics";
import type { Person } from "./Person";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function Context({ person, text, time }: { person?: Person; text: string; time?: string }) {
	return (
		<div className={cn(s.root, s.meta, b.context)}>
			{person && (
				<>
					<Avatar person={person} size={portrait.tiny} />
					<bdi>{person.name}</bdi>
				</>
			)}
			{text}
			{time !== undefined && <Timestamp time={time} />}
		</div>
	);
}
