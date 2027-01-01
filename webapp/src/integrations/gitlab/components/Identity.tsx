import { cn } from "cn";
import { Avatar, AvatarImage, AvatarFallback } from "@/components/ui/avatar";
import type { Register } from "@/domain/integrations/contract/define-integration";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { getInitials } from "@/domain/people/avatar";
import { hasText } from "@/lib/text";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface Actor {
	name: string;
	id?: number;
	avatarUrl?: string;
	/** Empty when the tool reported no username. */
	handle: string;
	/** `unknown` is an account that the tool no longer names. */
	type?: "group" | "bot" | "unknown";
	role?: "Owner" | "Maintainer" | "Developer" | "Reporter" | "Planner" | "Guest";
}

export function GitLabAvatar({
	actor,
	size = glSize.large,
}: {
	actor: Actor;
	size?: 16 | 24 | 32 | 48;
}) {
	const { name, handle, type, avatarUrl, id } = actor;

	const initials = getInitials(name, handle);
	const letters = size === glSize.icon ? initials.at(0) : initials;
	let symbol = type === "bot" ? <icon.Tanuki size={(size * 2) / 3} /> : letters;
	if (type === "unknown") {
		symbol = <icon.User size={(size * 2) / 3} />;
	}
	const seed = type === "unknown" ? 6 : (id ?? (handle.codePointAt(0) ?? 0) + handle.length);
	const props = {
		className: cn(css.base, css.avatar),
		"data-gl-size": size,
		"data-color": seed % 7,
		"aria-label": name,
		title: name,
	};
	if (hasText(avatarUrl)) {
		return (
			<Avatar {...props} shape={type === "group" ? "square" : "round"} role="img">
				<AvatarImage src={avatarUrl} alt="" referrerPolicy="no-referrer" />
				<AvatarFallback className={css.initials}>{symbol}</AvatarFallback>
			</Avatar>
		);
	}
	return (
		<span {...props} data-shape={type} role="img">
			{symbol}
		</span>
	);
}

export function GitLabIdentity({ actor, register }: { actor: Actor; register: Register }) {
	const native = register === "native";
	return (
		<span className={cn(css.base, css.row)}>
			<GitLabAvatar actor={actor} size={native ? glSize.profile : glSize.large} />
			<span className={native ? css.stack : css.row}>
				<bdi className={css.strong}>{actor.name}</bdi>
				{hasText(actor.handle) && (
					<bdi className={css.subtle} dir="ltr">
						@{actor.handle}
					</bdi>
				)}
			</span>
			{actor.type === "bot" && <span className={css.tag}>Bot</span>}
			{actor.role && <span className={css.tag}>{actor.role}</span>}
		</span>
	);
}
