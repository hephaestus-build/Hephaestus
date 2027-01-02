import { cn } from "cn";
import { RichText, type Body } from "./Message";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface ListLine {
	text: Body;
	children?: readonly Body[];
}
export function RichList({
	items,
	variant = "bullet",
	start = 1,
}: {
	items: readonly ListLine[];
	variant?: "bullet" | "ordered";
	start?: number;
}) {
	const contents = items.map((item, index) => (
		<li key={index}>
			<RichText text={item.text} />
			{item.children && (
				<ul>
					{item.children.map((line, i) => (
						<li key={i}>
							<RichText text={line} />
						</li>
					))}
				</ul>
			)}
		</li>
	));
	return variant === "ordered" ? (
		<ol className={cn(s.root, b.list)} start={start}>
			{contents}
		</ol>
	) : (
		<ul className={cn(s.root, b.list)}>{contents}</ul>
	);
}
