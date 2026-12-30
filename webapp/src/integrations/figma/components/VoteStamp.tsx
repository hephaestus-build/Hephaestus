import { cn } from "cn";
import { Stamp, type StampKind } from "./Stamp";
import v from "./Vote.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function VoteStamp({ kind, size = 32 }: { kind: StampKind; size?: number }) {
	return (
		<span className={cn(s.root, v.stamp)}>
			<Stamp kind={kind} size={size} />
			<svg aria-hidden viewBox="0 0 16 16" strokeLinejoin="round">
				<path d="M8 1.5Q9 7 14.5 8 9 9 8 14.5 7 9 1.5 8 7 7 8 1.5Z" />
			</svg>
			<span className="sr-only">Vote</span>
		</span>
	);
}
