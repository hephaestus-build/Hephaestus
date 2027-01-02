import { cn } from "cn";
import s from "@/integrations/figma/foundations/tokens.module.css";
import j from "@/integrations/figma/items/board/FigJam.module.css";
// Stamps persist on the board. The emoji in the center of the wheel are temporary emotes.
// https://help.figma.com/hc/en-us/articles/1500004290981-Stamps-emotes-and-high-fives
const stamps = {
	flame: {
		label: "Fire",
		path: "M15 1C19 7 11 8 19 14Q23 11 22 8C36 26 15 35 6 24Q0 16 11 9Q14 7 15 1Z",
	},
	heart: {
		label: "Heart",
		path: "M15 27 3.8 15.6C-2 8.3 7 0 13 5.3L15 7l2-1.7C23 0 32 8.3 26.2 15.6Z",
	},
	up: {
		label: "Thumbs up",
		path: "M3 13h4v13H3zm6 0c5-3 6-7 6-11 5-1 6 3 4 9h6q5 1 1 5 2 2-1 4 1 3-2 4 0 3-3 3L9 26Z",
	},
	down: {
		label: "Thumbs down",
		path: "M27 17h-4V4h4zm-6 0c-5 3-6 7-6 11-5 1-6-3-4-9H5q-5-1-1-5-2-2 1-4-1-3 2-4 0-3 3-3l11 1Z",
	},
	star: {
		label: "Star",
		path: "M15 2l4.3 8 9 1.4-6.5 6.4 1.5 9.2L15 22.8 6.7 27l1.5-9.2-6.5-6.4 9-1.4Z",
	},
	plus: { label: "+1", path: "M1 14h5V9h4v5h5v4h-5v5H6v-5H1zM14 8q7-.6 8-5h5v24h-7V12l-6 1z" },
	question: {
		label: "Question mark",
		path: "M5 10Q6 1 16 1c8 0 11 5 9 10-1 3-5 5-7 6v3h-7v-4c0-3 7-5 7-8q0-2-3-2-2 0-3 4Zm6 13h7v6h-7z",
	},
};
export type StampKind = keyof typeof stamps;

export function Stamp({ kind, size = 36 }: { kind: StampKind; size?: number }) {
	const stamp = stamps[kind];
	return (
		<svg
			viewBox="-3 -3 36 36"
			role="img"
			aria-label={stamp.label}
			width={size}
			height={size}
			className={cn(s.scheme, j.stamp)}
			data-stamp={kind}
		>
			<path d={stamp.path} strokeWidth="5.5" strokeLinejoin="round" />
			<path
				d={stamp.path}
				fill="currentColor"
				stroke="currentColor"
				strokeWidth="1.2"
				strokeLinejoin="round"
			/>
		</svg>
	);
}
