import {
	AppsIcon,
	HubotIcon,
	OrganizationIcon,
	PeopleIcon,
	PersonIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { getInitials } from "@/domain/people/avatar";
import { metrics } from "@/integrations/github/foundations/metrics";
import { firstNonBlank } from "@/lib/text";
import { Label as Badge } from "./Label";
import s from "@/integrations/github/foundations/Primer.module.css";

const symbols = {
	person: PersonIcon,
	team: PeopleIcon,
	organization: OrganizationIcon,
	bot: HubotIcon,
	app: AppsIcon,
	unknown: PersonIcon,
};
export interface GitHubActor {
	/** `unknown` is an account that the tool no longer names. Its `login` is the text to show. */
	kind: keyof typeof symbols;
	login: string;
	name?: string;
	avatar?: string;
	role?:
		| "Author"
		| "Member"
		| "Contributor"
		| "Collaborator"
		| "Owner"
		| "First-time contributor"
		| "Code owner";
}
export function GitHubAvatar({
	actor,
	size = metrics.avatar,
}: {
	actor: GitHubActor;
	size?: number;
}) {
	const SymbolIcon = symbols[actor.kind];
	return (
		<Avatar
			aria-hidden
			className={cn(s.base, s.avatar)}
			data-square={(actor.kind !== "person" && actor.kind !== "unknown") || undefined}
			style={{ "--face": `${size}px` }}
		>
			<AvatarImage alt="" src={actor.avatar} referrerPolicy="no-referrer" />
			<AvatarFallback className="bg-transparent text-inherit">
				{actor.kind === "person" ? (
					<span className={s.initials}>{getInitials(actor.name, actor.login)}</span>
				) : (
					<SymbolIcon size={size * 0.75} />
				)}
			</AvatarFallback>
		</Avatar>
	);
}
export function GitHubIdentity({
	actor,
	register = "native",
}: {
	actor: GitHubActor;
	register?: Register;
}) {
	const kind = actor.kind === "app" ? "App" : undefined;
	const badge = actor.kind === "bot" ? "bot" : kind;
	return (
		<span className={cn(s.base, s.who, register === "compact" && s.compact)}>
			<GitHubAvatar actor={actor} size={register === "compact" ? metrics.icon : metrics.avatar} />
			<bdi>
				{/* GitHub names a person by the login wherever it shows work. */}
				{actor.kind === "person" ? actor.login : firstNonBlank(actor.name?.trim(), actor.login)}
			</bdi>
			{badge && <Badge text={badge} tone="secondary" />}
			{actor.role && <Badge text={actor.role} tone="secondary" />}
		</span>
	);
}
export function GitHubAvatars({
	actors,
	register = "native",
}: {
	actors: readonly GitHubActor[];
	register?: Register;
}) {
	if (actors.length === 0) {
		return null;
	}
	return (
		<span
			role="img"
			aria-label={actors.map((a) => a.login).join(", ")}
			className={cn(s.base, s.pile)}
		>
			{actors.map((a) => (
				<GitHubAvatar
					key={a.login}
					actor={a}
					size={register === "compact" ? metrics.stackCompact : metrics.stack}
				/>
			))}
		</span>
	);
}
