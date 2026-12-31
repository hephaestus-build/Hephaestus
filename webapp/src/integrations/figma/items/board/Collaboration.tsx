import { cn } from "cn";
import type { Surface } from "@/integrations/figma/examples/Design";
import c from "./Collaboration.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export interface Participant {
	name: string;
	color: "violet" | "blue" | "green" | "pink" | "orange";
}

export function Avatar({ person }: { person: Participant }) {
	return (
		<span aria-hidden className={cn(s.scheme, c.face, c.tint)} data-color={person.color}>
			{/^./u.exec(person.name)?.[0]}
		</span>
	);
}

export function Cursor({
	person,
	message,
	register = "native",
}: Surface & { person: Participant; message?: string }) {
	return (
		<span
			className={cn(s.root, c.cursor, c.tint)}
			data-color={person.color}
			data-chat={Boolean(message)}
			data-register={register}
		>
			<svg aria-hidden width="20" height="22" viewBox="0 0 20 22">
				<path
					d="M1 1 19 9 11 12 8 21Z"
					strokeWidth="1.5"
					strokeLinejoin="round"
					fill="currentColor"
				/>
			</svg>
			<span>
				{message !== undefined && (
					<span className={register === "native" ? "sr-only" : undefined}>{person.name} · </span>
				)}
				<bdi>{message ?? person.name}</bdi>
			</span>
		</span>
	);
}
