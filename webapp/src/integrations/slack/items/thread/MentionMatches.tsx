import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Avatar } from "@/integrations/slack/components/Avatar";
import { Shortcut } from "@/integrations/slack/foundations/glyphs";
import { portrait } from "@/integrations/slack/foundations/metrics";
import { Mention } from "./Mention";
import type { Person } from "./Person";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function MentionMatches({
	query,
	candidates,
	register = "native",
}: {
	query: string;
	candidates: readonly Person[];
	register?: Register;
}) {
	return (
		<div data-register={register} className={cn(s.root, s.stack)}>
			<div className={cn(s.stack, s.inset, s.paper, s.floating)}>
				{candidates.map((person, index) => (
					<div className={s.row} key={index}>
						<Avatar person={person} size={portrait.reply} />
						<bdi>{person.name}</bdi>
						<small>{person.title}</small>
					</div>
				))}
			</div>
			<div className={cn(s.row, s.inset, s.paper)}>
				<Shortcut />
				<span className={s.grow}>
					<Mention kind="ambiguous" text={query} /> Can you check the route?
				</span>
			</div>
		</div>
	);
}
