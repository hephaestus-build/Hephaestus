import { cn } from "cn";
import { Avatar, AvatarImage, AvatarFallback } from "@/components/ui/avatar";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { getInitials } from "@/lib/avatar";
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
