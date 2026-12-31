import type { Glyph } from "@/integrations/define-integration";
import { icon } from "./metrics";

function symbol(path: string): Glyph {
	return function SlackGlyph({ size = icon.standard, className, "aria-hidden": hidden = true }) {
		return (
			<svg
				viewBox="0 0 20 20"
				fill="none"
				stroke="currentColor"
				strokeWidth="1.65"
				strokeLinecap="round"
				strokeLinejoin="round"
				width={size}
				height={size}
				aria-hidden={hidden}
				className={className}
			>
				<path d={path} />
			</svg>
		);
	};
}

export const Channel = symbol("M7.8 2.8 5 17.2M14.8 2.8 12 17.2M3.3 7.3h14M2.3 12.7h14");
export const Private = symbol(
	"M6 8V6a4 4 0 1 1 8 0v2M5.5 8h9A1.5 1.5 0 0 1 16 9.5V16a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 4 16V9.5A1.5 1.5 0 0 1 5.5 8ZM10 12v1.7",
);
export const Connect = symbol(
	"m1.6 9.2 4.7-4.7a1.1 1.1 0 0 1 1.6 0l4.7 4.7a1.1 1.1 0 0 1 0 1.6l-4.7 4.7a1.1 1.1 0 0 1-1.6 0l-4.7-4.7a1.1 1.1 0 0 1 0-1.6ZM11 5.6l1.1-1.1a1.1 1.1 0 0 1 1.6 0l4.7 4.7a1.1 1.1 0 0 1 0 1.6l-4.7 4.7a1.1 1.1 0 0 1-1.6 0L11 14.4M9 8 7.3 9.7q-.3.3 0 .6L9 12",
);
export const Message = symbol(
	"M17.9 9.6a7.8 7.8 0 1 0-5.3 7.4l5.2 1-1.1-4.1a7.7 7.7 0 0 0 1.2-4.3ZM6.5 8h7M6.5 11.6h4.8",
);
export const Thread = symbol(
	"M14.5 8a6.3 6.3 0 1 0-12.6 0c0 1.4.4 2.6 1.1 3.6l-1 3.2 3.9-1a6.3 6.3 0 0 0 8.6-5.8Zm2.6.1q2.2 3.3 0 6.7l.9 3.1-3.4-.8a6.1 6.1 0 0 1-5.7-.5",
);
export const Canvas = symbol(
	"M4.6 2h10.8A1.6 1.6 0 0 1 17 3.6V12l-6 6H4.6A1.6 1.6 0 0 1 3 16.4V3.6A1.6 1.6 0 0 1 4.6 2ZM11 18v-4.4a1.6 1.6 0 0 1 1.6-1.6H17M6.6 6h6.8M6.6 9.6h4.1",
);
export const List = symbol("M3 3h14v14H3zM3 8h14M3 12.5h14M8 3v14");
export const Huddle = symbol(
	"M2.2 11.2V10A7.8 7.8 0 0 1 17.8 10v1.2M4.5 10.5H6v6.8H4.5a2.3 2.3 0 0 1-2.3-2.3v-2.2a2.3 2.3 0 0 1 2.3-2.3ZM15.5 10.5H14v6.8h1.5a2.3 2.3 0 0 0 2.3-2.3v-2.2a2.3 2.3 0 0 0-2.3-2.3Z",
);
export const Reaction = symbol(
	"M17.6 9.3A7.7 7.7 0 1 1 11 2.4M6.8 12a3.7 3.7 0 0 0 6.4 0M7 8v.8M12 8v.8M15.9 1.5V6.7M13.3 4.1h5.2",
);
export const Broadcast = symbol("M3.5 5.5v5a3 3 0 0 0 3 3h10M13 10l3.5 3.5L13 17M10 6l6-3v4z");
export const Sound = symbol("M2.5 8.5v3M6.3 5.8v8.4M10 2v16M13.7 6.8v6.4M17.5 9v2");
export const Later = symbol("M4.5 4q0-2 2-2h7q2 0 2 2v13.6L10 14l-5.5 3.6Z");
export const Pin = symbol(
	"M9.6 2.7 17.3 10.4M11 4 6.9 8.1l-4 .2 8.8 8.8.2-4L16 9M7.3 12.7 2.5 17.5",
);
export const Write = symbol("m3 13 9.8-9.8a2.8 2.8 0 0 1 4 4L7 17l-5 1zM11 5l4 4");
export const Schedule = symbol(
	"M17.9 10a7.9 7.9 0 1 1-15.8 0 7.9 7.9 0 1 1 15.8 0ZM10 5.2v5l3.1 2",
);
export const Workflow = symbol(
	"M5.9 6.1A2.2 2.2 0 1 1 1.5 6a2.2 2.2 0 0 1 4.4.1ZM14.1 13.9a2.2 2.2 0 1 1 4.4.1 2.2 2.2 0 0 1-4.4-.1ZM6 6h4a4 4 0 1 0 0 8h4M10 3l3 3-3 3",
);
export const Direct = symbol(
	"M15 10V7.5a5 5 0 1 0-10 0M3.3 12.5c0-2.5 2-4.1 4.5-4.1 2.4 0 4.5 1.7 4.5 4.1s-2 4.3-4.6 4.3l-1.9-.3-2.9.9.9-2.3a5 5 0 0 1-.5-2.6ZM15 8.7q2 1 2 3.9h-1.8",
);
export const Document = symbol("M4 2h7l5 5v11H4ZM11 2v5h5M7 11h6M7 14h4");
export const Group = symbol(
	"M12 6a3.5 3.5 0 1 1-7 0 3.5 3.5 0 1 1 7 0zM2 17c0-7 12.8-7 12.8 0M15 4q4 2.5 0 5M16 12q2 1 2 4",
);
export const ChannelArchive = symbol("M2 3h16v4H2ZM4 7v10h12V7m-8 4h4");
