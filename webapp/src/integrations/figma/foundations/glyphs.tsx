import { cn } from "cn";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
import s from "./tokens.module.css";

// Original line drawings based on the Layers panel, file browser and editor tools.
// https://help.figma.com/hc/en-us/articles/15297425105303-Explore-design-files
// https://help.figma.com/hc/en-us/articles/15300412458647-Explore-FigJam-files
const paths = {
	search: "M11 7a4.5 4.5 0 1 1-9 0 4.5 4.5 0 1 1 9 0Zm-1 3.5 4 4",
	right: "m6 4 4 4-4 4",
	list: "M2 4h.3M2 8h.3M2 12h.3M5 4h9m-9 4h9m-9 4h9",
	bold: "M5 2h3q6 0 2 5 5 6-1 7H5zM5 7h5M6 2v12",
	strike: "M12 5Q12 2 8 2q-6 0-3 5m5 2q4 5-2 5-4 0-4-3M1 8h14",
	agent: "M7 2q0 6 6 6-6 0-6 6 0-6-6-6 6 0 6-6ZM13 1v4m-2-2h4",
	hand: "M5 9V3a1 1 0 0 1 2 0v4-5a1 1 0 0 1 2 0v5-4a1 1 0 0 1 2 0v5-3a1 1 0 0 1 2 0v5c0 5-7 6-9 2L1.5 8Q1 6 3 7l2 2",
	author: "M5 5a3 3 0 1 0 6 0 3 3 0 1 0-6 0ZM2 14a6 5 0 0 1 12 0Z",
	horizontal: "M2 8h12m-5-5 5 5-5 5",
	vertical: "M8 2v12m-5-5 5 5 5-5",
	wrap: "M2 4h9q5 0 2 6H2m3-3-3 3 3 3",
	gap: "M3 2v12m10-12v12M6 6v4h4V6Z",
	insetX: "M2 2v12M14 2v12M5 5h6v6H5Z",
	insetY: "M2 2h12M2 14h12M5 5h6v6H5Z",
	align:
		"M3 4v9M3 1v1m0 0a2 2 0 0 1 0 4 2 2 0 0 1 0-4M12 1v7m0 4v3m0-7a2 2 0 1 1 0 4 2 2 0 1 1 0-4",
	corners: "M2 6V2h4m4 0h4v4M2 10v4h4m4 0h4v-4",
	grid: "M2 2h12v12H2zM2 8h12M8 2v12",
	color: "M8 1q8 8 4 12a6 6 0 0 1-8 0Q0 9 8 1Zm-2 9a2 2 0 0 0 2 2",
	boolean: "M5 4h6a4 4 0 0 1 0 8H5a4 4 0 0 1 0-8Zm-1 4a1.5 1.5 0 1 0 3 0 1.5 1.5 0 1 0-3 0",
	library: "M2 3h3v11H2Zm5 0v11m2-10 3-1 3 10-3 1z",
	duplicate: "M5 5h9v9H5zM2 11V2h9",
	cell: "M1 2h14v12H1ZM1 6h14M6 6v8M6 10h9",
	codeblock: "M1.5 2h13v12h-13ZM6 6 4 8l2 2m4-4 2 2-2 2",
	sidebar: "M1 3h14v10H1ZM6 3v10",
	minus: "M2 8h12",
	collapse: "M4.5 2 8 5.5 11.5 2M4.5 14 8 10.5 11.5 14",
	settings:
		"M1 4h4m3 0h7M1 12h7m3 0h4M5 4a1.5 1.5 0 1 1 3 0 1.5 1.5 0 1 1-3 0M8 12a1.5 1.5 0 1 1 3 0 1.5 1.5 0 1 1-3 0",
	frame: "M5 1.5v13m6-13v13M1.5 5h13m-13 6h13",
	section: "M3 2.5h10q1 0 1 1v9q0 1-1 1H3q-1 0-1-1v-9q0-1 1-1ZM2 6h6V2.5",
	page: "M3.5 1.5H10l3 3v10H3.5zM10 1.5v3h3",
	folder: "M1.5 4q0-1 1-1h4l2 2h5q1 0 1 1v6q0 1-1 1h-11q-1 0-1-1z",
	branch: "M1.5 3.5h2a2 2 0 0 1 2 2v3a3 3 0 0 0 3 3h5m-3-3 3 3-3 3M9 3.5h5.5",
	merge: "M1.5 12.5h2a2 2 0 0 0 2-2v-3a4 4 0 0 1 4-4H14m-3-3 3 3-3 3M1.5 3.5h4",
	instance: "m8 1.5 6.5 6.5-6.5 6.5L1.5 8z",
	set: "m8 1 2.8 2.8L8 6.6 5.2 3.8zM3.8 5.2 6.6 8l-2.8 2.8L1 8zm8.4 0L15 8l-2.8 2.8L9.4 8zM8 9.4l2.8 2.8L8 15l-2.8-2.8z",
	variant: "M8 1.5 14.5 8 8 14.5 1.5 8zM5 10 10 5m-2 7 4-4",
	text: "M3 5V3h10v2M8 3v10m-2 0h4",
	box: "M2.5 2.5h11v11h-11z",
	layout: "M2 3h12v10H2zM5 6v4m3-4v4m3-4v4",
	variable: "m8 1.5 6 3.25v6.5L8 14.5l-6-3.25v-6.5zM2 4.75 8 8l6-3.25M8 8v6.5",
	eye: "M1 8q7-9 14 0-7 9-14 0ZM6 8a2 2 0 1 1 4 0 2 2 0 1 1-4 0",
	hidden: "M1.5 1.5l13 13M2 6.7 1 8q3.5 5 8 4M6 4q5-1 9 4l-1.6 1.9",
	lock: "M3 7h10v7H3zM5 7V5a3 3 0 1 1 6 0v2",
	sticky: "M2 2h12v8l-4 4H2zm8 12v-4h4",
	shape: "M2 2h7v7H2zm5 9a4 4 0 1 0 4-4",
	table: "M1.5 2.5h13v11h-13zM2 6h12M2 10h12M8 3v10",
	connector: "M1 12h4q2 0 2-2V6q0-2 2-2h6m-3-3 3 3-3 3",
	vector:
		"m1.5 1.5 9 3 2 5-3 3-5-2zM9.5 12.5l2 2 3-3-2-2M2 2l4.5 4.5M6 7.5a1.5 1.5 0 1 0 3 0 1.5 1.5 0 1 0-3 0",
	pointer: "M2 1.5 14 7l-5 2-2 5z",
	comment: "M1.5 8a6.5 6.5 0 1 1 6.5 6.5H1.5Z",
	reply: "M6 3 1 8l5 5M1 8h8q5 0 5 5",
	stamp: "M2 14h12M2 11.5v-2l4-1.5V6a3 3 0 1 1 4 0v2l4 1.5v2z",
	clock: "M1.5 8a6.5 6.5 0 1 1 13 0 6.5 6.5 0 1 1-13 0M8 4v4l3 1.5",
	version: "M1.5 5a6.5 6.5 0 1 1 0 6m0-9.5v4H5M8 4v4l3 2",
	check: "M3 8l3 4 7-9",
	resolved: "M1.5 8a6.5 6.5 0 1 1 13 0 6.5 6.5 0 1 1-13 0M5 8l2 3 4-6",
	code: "m4.5 4-3.5 4 3.5 4m7-8L15 8l-3.5 4M9.5 3 6.5 13",
	alert: "M8 1 15 14H1Zm0 5v3m0 2v.3",
	dash: "M3 8h10",
	archive: "M1.5 2h13v3h-13zM3 5v9h10V5M6 8h4",
	trash: "M2 4h12M4 4l.5 10h7L12 4M6 4V2h4v2M7 7v4m2-4v4",
	play: "M4 2.5 13 8l-9 5.5z",
	team: "M4 5a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0M1 13q0-4 5.5-4T12 13zm10-6a2 2 0 0 0 0-4m1 6q3 0 3 4",
	plus: "M2 8h12M8 2v12",
	send: "M8 14V2M3 7l5-5 5 5",
	close: "M3 3l10 10M13 3 3 13",
	more: "M3 8h.1m4.9 0h.1m4.9 0h.1",
	down: "m4.5 6 3.5 3.5L11.5 6",
	spotlight:
		"M6.5 8a1.5 1.5 0 1 1 3 0 1.5 1.5 0 1 1-3 0M5 5Q2 8 5 11m6-6q3 3 0 6M3 3q-5 5 0 10M13 3q5 5 0 10",
	link: "M6 5 8 3a3.5 3.5 0 0 1 5 5l-2 2M5 6 3 8a3.5 3.5 0 0 0 5 5l2-2M6 10l4-4",
	publish: "M8 11V1.5m-4 4 4-4 4 4M2 10v4h12v-4",
	unknown: "M1.5 8a6.5 6.5 0 1 1 13 0 6.5 6.5 0 1 1-13 0M6 6a2 2 0 1 1 3 2Q8 8.5 8 9.5M8 11.5v.1",
	star: "m8 1 2.1 4.5 4.9.5-3.7 3.5.9 5L8 12l-4.2 2.5.9-5L1 6l4.9-.5z",
} as const;

export type SymbolName = keyof typeof paths | "component" | "design" | "jam";

export function SymbolIcon({
	name,
	size = 16,
	className,
}: {
	name: SymbolName;
	size?: number;
	className?: string;
}) {
	if (name === "design" || name === "jam") {
		return (
			<svg
				aria-hidden
				className={cn(s.scheme, s.fileIcon, className)}
				data-icon={name}
				width={size}
				height={size}
				viewBox="0 0 20 20"
				fill="none"
			>
				<path d="M3 2q0-1 1-1h10l4 4v13q0 1-1 1H4q-1 0-1-1z" fill="currentColor" />
				<path d="M14 1v4h4" opacity=".56" />
				<path
					strokeLinecap="round"
					strokeLinejoin="round"
					strokeWidth="1.1"
					d={
						name === "jam"
							? "m6 6 2 .3 6.5 6.5-1.7 1.7-6.5-6.5zM8 7l-1 1"
							: "m6 6 6 2 1.3 3-2.3 2.3L8 12zM11 13.3l1.5 1.5 2.3-2.3-1.5-1.5M6 6l4 4"
					}
				/>
			</svg>
		);
	}
	return (
		<svg
			aria-hidden
			width={size}
			height={size}
			viewBox="0 0 16 16"
			fill="none"
			stroke="currentColor"
			strokeWidth={name === "more" ? 2 : 1.15}
			strokeLinejoin="round"
			strokeLinecap="round"
			className={className}
			data-icon={name}
		>
			{name === "component" ? (
				<path fill="currentColor" stroke="none" d={paths.set} />
			) : (
				<path d={paths[name]} />
			)}
		</svg>
	);
}

export function glyph(name: SymbolName): Glyph {
	return function FigmaGlyph({ size, className }) {
		return <SymbolIcon name={name} size={size} className={className} />;
	};
}
