import styles from "@/integrations/outline/foundations/Colors.module.css";

export function EditorHeading({ level, title }: { level: 1 | 2 | 3 | 4 | 5 | 6; title: string }) {
	const Tag = ({ 1: "h2", 2: "h2", 3: "h3", 4: "h4", 5: "h5", 6: "h6" } as const)[level];
	return (
		<Tag className={styles.editorHeading} dir="auto" data-level={level}>
			{title}
		</Tag>
	);
}
