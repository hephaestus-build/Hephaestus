import { editorColors } from "@/integrations/outline/foundations/tokens";
import { Highlight } from "./Highlight";
import { TextColor } from "./TextColor";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function ColorPalette() {
	return (
		<table className={styles.table}>
			<thead>
				<tr>
					<th>Text</th>
					<th>Highlight</th>
					<th>Cell</th>
				</tr>
			</thead>
			<tbody>
				{editorColors.map((tone) => (
					<tr key={tone}>
						<td>
							<TextColor tone={tone}>{tone}</TextColor>
						</td>
						<td>
							<Highlight tone={tone}>{tone}</Highlight>
						</td>
						<td data-editor-color={tone}>{tone}</td>
					</tr>
				))}
			</tbody>
		</table>
	);
}
