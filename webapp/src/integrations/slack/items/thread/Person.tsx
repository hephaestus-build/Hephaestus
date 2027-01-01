import { cn } from "cn";
import { ClockIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Avatar as Photo } from "@/integrations/slack/components/Avatar";
import { Presence } from "@/integrations/slack/components/Presence";
import { Connect } from "@/integrations/slack/foundations/glyphs";
import { portrait, icon } from "@/integrations/slack/foundations/metrics";
import { Name } from "./Name";
import p from "./person.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface Person {
	name: string;
	/** The tool gave no name for this account. The face is a neutral glyph, never initials. */
	unknown?: true;
	photo?: string;
	role?:
		| "Member"
		| "Workspace Owner"
		| "Workspace Admin"
		| "Single-Channel Guest"
		| "Multi-Channel Guest"
		| "Deactivated account"
		| "App"
		| "Workflow";
	organization?: { name: string; logo: string };
	presence?: "Active" | "Away" | "Notifications paused" | "In a huddle";
	status?: { emoji: string; text: string };
	title?: string;
	localTime?: string;
}

export function SlackPerson({
	person,
	register = "native",
}: {
	person: Person;
	register?: Register;
}) {
	const compact = register === "compact";
	return (
		<div
			data-register={register}
			className={cn(s.root, s.row, p.person, !compact && [s.paper, s.inset, s.floating])}
		>
			<Photo person={person} size={compact ? portrait.inline : portrait.profile} />
			<div className={s.grow}>
				<div className={s.row}>
					<Name person={person} />
					{person.presence && <Presence value={person.presence} />}
				</div>
				{person.title !== undefined && <div>{person.title}</div>}
				{person.organization && (
					<div className={s.meta}>
						<Connect />
						{person.organization.name}
					</div>
				)}
				{person.role && person.role !== "App" && person.role !== "Workflow" && (
					<div className={s.meta}>{person.role}</div>
				)}
			</div>
			{(person.presence !== undefined ||
				person.localTime !== undefined ||
				person.status !== undefined) && (
				<div className={p.details}>
					{person.status && (
						<div className={s.row}>
							{person.status.emoji} {person.status.text}
						</div>
					)}
					{person.presence && (
						<div className={s.meta}>
							<Presence value={person.presence} />
							{person.presence}
						</div>
					)}
					{person.localTime !== undefined && (
						<div className={s.meta}>
							<ClockIcon aria-hidden size={icon.meta} />
							{person.localTime} local time
						</div>
					)}
				</div>
			)}
		</div>
	);
}
