import { CaretDown, Copy, TextWrap } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function CodeBlock({
	language,
	text,
	wrap = false,
}: {
	language: string;
	text: string;
	wrap?: boolean;
}) {
	return (
		<div className={styles.codeBlock}>
			<div className={styles.row}>
				<span dir="auto">{language}</span>
				<CaretDown size={iconSize.disclosure} />
				<TextWrap size={iconSize.action} className={styles.push} />
				<Copy size={iconSize.action} />
			</div>
			<pre dir="ltr" data-wrap={wrap}>
				<code>{text}</code>
			</pre>
		</div>
	);
}
